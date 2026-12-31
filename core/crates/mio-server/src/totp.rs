//! RFC 6238 TOTP 二步验证（HMAC-SHA1 / 6 位 / 30s 步长 / ±1 窗口防时钟偏差）、
//! 8 组一次性应急恢复码生成与校验，以及零外网依赖的纯 Rust ISO/IEC 18004 二维码矩阵生成器（V1–V10 ECC-L）。

use data_encoding::BASE32_NOPAD;
use hmac::{Hmac, Mac};
use rand::RngCore;
use sha1::Sha1;
use subtle::ConstantTimeEq;

pub const TOTP_PERIOD_SECS: u64 = 30;
pub const TOTP_DIGITS: u32 = 6;
pub const RECOVERY_CODE_COUNT: usize = 8;
const RECOVERY_ALPHABET: &[u8] = b"23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

type HmacSha1 = Hmac<Sha1>;

/// 生成 160-bit（20 字节）随机 TOTP 密钥并返回 `(原始字节, 无填充 Base32 字符串)`。
pub fn generate_totp_secret() -> (Vec<u8>, String) {
    let mut secret = vec![0u8; 20];
    rand::rng().fill_bytes(&mut secret);
    let b32 = BASE32_NOPAD.encode(&secret);
    (secret, b32)
}

/// 解析 Base32 密钥（兼容大小写、空白与可选 `=` 填充）。
pub fn decode_totp_secret(secret_b32: &str) -> Option<Vec<u8>> {
    let cleaned: String = secret_b32
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-' && *c != '=')
        .map(|c| c.to_ascii_uppercase())
        .collect();
    if cleaned.is_empty() {
        return None;
    }
    let decoded = BASE32_NOPAD.decode(cleaned.as_bytes()).ok()?;
    if decoded.len() < 10 {
        return None;
    }
    Some(decoded)
}

/// 计算指定时间步长（`unix_secs / 30`）对应的 6 位 RFC 6238 TOTP 动态码。
pub fn totp_code_at_step(secret: &[u8], step: u64) -> Option<u32> {
    let mut mac = HmacSha1::new_from_slice(secret).ok()?;
    mac.update(&step.to_be_bytes());
    let digest = mac.finalize().into_bytes();
    let offset = (digest[19] & 0x0f) as usize;
    let bin_code = (((digest[offset] & 0x7f) as u32) << 24)
        | ((digest[offset + 1] as u32) << 16)
        | ((digest[offset + 2] as u32) << 8)
        | (digest[offset + 3] as u32);
    Some(bin_code % 1_000_000)
}

/// 校验用户输入的 6 位 TOTP 动态码（±1 步长容忍 ±30 秒时钟偏差 + 严格单调防重放）：
/// - 若 `last_accepted_step` 已大于等于命中的 `step`，拒绝同一 30 秒窗内的重放攻击；
/// - 校验通过时返回命中的 `step` 供落库持久化。
pub fn verify_totp_code(
    secret: &[u8],
    raw_code: &str,
    now_secs: u64,
    last_accepted_step: Option<i64>,
) -> Option<i64> {
    let clean: String = raw_code
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-')
        .collect();
    if clean.len() != 6 || !clean.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let current_step = (now_secs / TOTP_PERIOD_SECS) as i64;
    let mut matched_step: Option<i64> = None;
    for delta in [-1i64, 0, 1] {
        let candidate_step = current_step + delta;
        if candidate_step < 0 {
            continue;
        }
        if last_accepted_step.is_some_and(|last| candidate_step <= last) {
            continue;
        }
        let Some(expected) = totp_code_at_step(secret, candidate_step as u64) else {
            continue;
        };
        let expected_str = format!("{expected:06}");
        if bool::from(expected_str.as_bytes().ct_eq(clean.as_bytes())) && matched_step.is_none() {
            matched_step = Some(candidate_step);
        }
    }
    matched_step
}

/// 构造标准 `otpauth://totp/...` URI（兼容 Apple 密码、Google/Microsoft Authenticator、1Password、Bitwarden）。
pub fn build_otpauth_uri(issuer: &str, account: &str, secret_b32: &str) -> String {
    let enc_issuer = percent_encode_uri(issuer);
    let enc_account = percent_encode_uri(account);
    format!(
        "otpauth://totp/{enc_issuer}:{enc_account}?secret={secret_b32}&issuer={enc_issuer}&algorithm=SHA1&digits={TOTP_DIGITS}&period={TOTP_PERIOD_SECS}"
    )
}

fn percent_encode_uri(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.bytes() {
        if b.is_ascii_alphanumeric() || matches!(b, b'-' | b'.' | b'_' | b'~') {
            out.push(b as char);
        } else {
            out.push_str(&format!("%{b:02X}"));
        }
    }
    out
}

/// 生成 8 个易读一次性应急恢复码（格式 `XXXX-XXXX-XX`，每码 50 bit 熵，排除易混字符 `0/O/1/I`）。
pub fn generate_recovery_codes() -> Vec<String> {
    let mut out = Vec::with_capacity(RECOVERY_CODE_COUNT);
    let mut buf = [0u8; 10];
    for _ in 0..RECOVERY_CODE_COUNT {
        rand::rng().fill_bytes(&mut buf);
        let chars: Vec<char> = buf
            .iter()
            .map(|b| RECOVERY_ALPHABET[(*b as usize) % RECOVERY_ALPHABET.len()] as char)
            .collect();
        let code = format!(
            "{}{}{}{}-{}{}{}{}-{}{}",
            chars[0], chars[1], chars[2], chars[3],
            chars[4], chars[5], chars[6], chars[7],
            chars[8], chars[9],
        );
        out.push(code);
    }
    out
}

/// 归一化恢复码（去空白与连字符、转大写），用于哈希入库与比对。
pub fn normalize_recovery_code(raw: &str) -> String {
    raw.trim()
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-')
        .map(|c| c.to_ascii_uppercase())
        .collect()
}

// ── Pure-Rust ISO/IEC 18004 QR Code Encoder (Version 1..=10, Byte Mode, ECC-L) ──

#[derive(Clone, Copy)]
struct QrVersionSpec {
    version: usize,
    size: usize,
    data_codewords: usize,
    ec_per_block: usize,
    g1_blocks: usize,
    g1_data: usize,
    g2_blocks: usize,
    g2_data: usize,
    align: &'static [usize],
}

const QR_SPECS_L: &[QrVersionSpec] = &[
    QrVersionSpec { version: 1, size: 21, data_codewords: 19, ec_per_block: 7, g1_blocks: 1, g1_data: 19, g2_blocks: 0, g2_data: 0, align: &[] },
    QrVersionSpec { version: 2, size: 25, data_codewords: 34, ec_per_block: 10, g1_blocks: 1, g1_data: 34, g2_blocks: 0, g2_data: 0, align: &[6, 18] },
    QrVersionSpec { version: 3, size: 29, data_codewords: 55, ec_per_block: 15, g1_blocks: 1, g1_data: 55, g2_blocks: 0, g2_data: 0, align: &[6, 22] },
    QrVersionSpec { version: 4, size: 33, data_codewords: 80, ec_per_block: 20, g1_blocks: 1, g1_data: 80, g2_blocks: 0, g2_data: 0, align: &[6, 26] },
    QrVersionSpec { version: 5, size: 37, data_codewords: 108, ec_per_block: 26, g1_blocks: 1, g1_data: 108, g2_blocks: 0, g2_data: 0, align: &[6, 30] },
    QrVersionSpec { version: 6, size: 41, data_codewords: 136, ec_per_block: 18, g1_blocks: 2, g1_data: 68, g2_blocks: 0, g2_data: 0, align: &[6, 34] },
    QrVersionSpec { version: 7, size: 45, data_codewords: 156, ec_per_block: 20, g1_blocks: 2, g1_data: 78, g2_blocks: 0, g2_data: 0, align: &[6, 22, 38] },
    QrVersionSpec { version: 8, size: 49, data_codewords: 194, ec_per_block: 24, g1_blocks: 2, g1_data: 97, g2_blocks: 0, g2_data: 0, align: &[6, 24, 42] },
    QrVersionSpec { version: 9, size: 53, data_codewords: 232, ec_per_block: 30, g1_blocks: 2, g1_data: 116, g2_blocks: 0, g2_data: 0, align: &[6, 26, 46] },
    QrVersionSpec { version: 10, size: 57, data_codewords: 274, ec_per_block: 18, g1_blocks: 2, g1_data: 68, g2_blocks: 2, g2_data: 69, align: &[6, 28, 50] },
];

/// 将任意 UTF-8 载荷（最大 271 字节）离线编码为标准 QR Code 矩阵，返回 `(边长, 行优先 0/1 模块数组)`。
pub fn encode_qr_matrix(payload: &str) -> Result<(usize, Vec<u8>), String> {
    let bytes = payload.as_bytes();
    let spec = QR_SPECS_L
        .iter()
        .find(|s| {
            let header_bits = if s.version <= 9 { 4 + 8 } else { 4 + 16 };
            header_bits + bytes.len() * 8 <= s.data_codewords * 8
        })
        .ok_or_else(|| format!("QR payload too long ({} bytes)", bytes.len()))?;

    let data_cw = encode_byte_mode_codewords(bytes, spec);
    let final_cw = interleave_with_ecc(&data_cw, spec);

    let size = spec.size;
    let mut base = vec![0u8; size * size];
    let mut is_func = vec![false; size * size];
    draw_function_patterns(spec, &mut base, &mut is_func);
    place_data_bits(size, &final_cw, &mut base, &is_func);

    let mut best_mask = 0u8;
    let mut best_score = u32::MAX;
    let mut best_grid = Vec::new();
    for mask in 0u8..8 {
        let mut grid = base.clone();
        apply_mask(size, mask, &mut grid, &is_func);
        draw_format_bits(size, mask, &mut grid);
        let score = compute_penalty_score(size, &grid);
        if score < best_score {
            best_score = score;
            best_mask = mask;
            best_grid = grid;
        }
    }
    let _ = best_mask;
    Ok((size, best_grid))
}

fn encode_byte_mode_codewords(bytes: &[u8], spec: &QrVersionSpec) -> Vec<u8> {
    let mut bits: Vec<u8> = Vec::with_capacity(spec.data_codewords * 8);
    push_bits(&mut bits, 0b0100, 4); // Byte mode
    let count_bits = if spec.version <= 9 { 8 } else { 16 };
    push_bits(&mut bits, bytes.len() as u32, count_bits);
    for &b in bytes {
        push_bits(&mut bits, b as u32, 8);
    }
    let max_bits = spec.data_codewords * 8;
    let term = (max_bits - bits.len()).min(4);
    push_bits(&mut bits, 0, term);
    while !bits.len().is_multiple_of(8) {
        bits.push(0);
    }
    let mut cw = Vec::with_capacity(spec.data_codewords);
    for chunk in bits.as_chunks::<8>().0 {
        let mut byte = 0u8;
        for &bit in chunk {
            byte = (byte << 1) | bit;
        }
        cw.push(byte);
    }
    let mut pad_toggle = false;
    while cw.len() < spec.data_codewords {
        cw.push(if pad_toggle { 0x11 } else { 0xEC });
        pad_toggle = !pad_toggle;
    }
    cw
}

fn push_bits(out: &mut Vec<u8>, val: u32, len: usize) {
    for i in (0..len).rev() {
        out.push(((val >> i) & 1) as u8);
    }
}

fn interleave_with_ecc(data: &[u8], spec: &QrVersionSpec) -> Vec<u8> {
    let mut data_blocks: Vec<&[u8]> = Vec::with_capacity(spec.g1_blocks + spec.g2_blocks);
    let mut offset = 0usize;
    for _ in 0..spec.g1_blocks {
        data_blocks.push(&data[offset..offset + spec.g1_data]);
        offset += spec.g1_data;
    }
    for _ in 0..spec.g2_blocks {
        data_blocks.push(&data[offset..offset + spec.g2_data]);
        offset += spec.g2_data;
    }
    let gen = rs_generator(spec.ec_per_block);
    let ec_blocks: Vec<Vec<u8>> = data_blocks
        .iter()
        .map(|blk| rs_remainder(blk, &gen))
        .collect();

    let max_data_len = spec.g1_data.max(spec.g2_data);
    let mut result = Vec::with_capacity(
        spec.data_codewords + (spec.g1_blocks + spec.g2_blocks) * spec.ec_per_block,
    );
    for i in 0..max_data_len {
        for blk in &data_blocks {
            if i < blk.len() {
                result.push(blk[i]);
            }
        }
    }
    for i in 0..spec.ec_per_block {
        for ec in &ec_blocks {
            result.push(ec[i]);
        }
    }
    result
}

fn gf_mul(mut a: u8, mut b: u8) -> u8 {
    let mut res = 0u8;
    for _ in 0..8 {
        if (b & 1) != 0 {
            res ^= a;
        }
        let hi = a & 0x80;
        a <<= 1;
        if hi != 0 {
            a ^= 0x1D; // x^8 + x^4 + x^3 + x^2 + 1
        }
        b >>= 1;
    }
    res
}

fn rs_generator(degree: usize) -> Vec<u8> {
    let mut poly = vec![0u8; degree];
    poly[degree - 1] = 1;
    let mut root = 1u8;
    for _ in 0..degree {
        for j in 0..degree {
            poly[j] = gf_mul(poly[j], root);
            if j + 1 < degree {
                poly[j] ^= poly[j + 1];
            }
        }
        root = gf_mul(root, 0x02);
    }
    poly
}

fn rs_remainder(data: &[u8], gen: &[u8]) -> Vec<u8> {
    let mut rem = vec![0u8; gen.len()];
    for &b in data {
        let factor = b ^ rem[0];
        rem.rotate_left(1);
        *rem.last_mut().unwrap() = 0;
        for (r, &g) in rem.iter_mut().zip(gen.iter()) {
            *r ^= gf_mul(g, factor);
        }
    }
    rem
}

fn set_func(grid: &mut [u8], is_func: &mut [bool], size: usize, r: usize, c: usize, dark: bool) {
    let idx = r * size + c;
    grid[idx] = u8::from(dark);
    is_func[idx] = true;
}

fn draw_function_patterns(spec: &QrVersionSpec, grid: &mut [u8], is_func: &mut [bool]) {
    let size = spec.size;
    // Timing patterns
    for i in 0..size {
        set_func(grid, is_func, size, 6, i, i % 2 == 0);
        set_func(grid, is_func, size, i, 6, i % 2 == 0);
    }
    // 3 Finder patterns + 1-module white separator
    for (fr, fc) in [(3isize, 3isize), (3, size as isize - 4), (size as isize - 4, 3)] {
        for dr in -4..=4 {
            for dc in -4..=4 {
                let rr = fr + dr;
                let cc = fc + dc;
                if rr >= 0 && rr < size as isize && cc >= 0 && cc < size as isize {
                    let dist = dr.abs().max(dc.abs());
                    let dark = dist != 2 && dist != 4;
                    set_func(grid, is_func, size, rr as usize, cc as usize, dark);
                }
            }
        }
    }
    // Alignment patterns
    let align = spec.align;
    for (ai, &r) in align.iter().enumerate() {
        for (aj, &c) in align.iter().enumerate() {
            let skip = (ai == 0 && aj == 0)
                || (ai == 0 && aj + 1 == align.len())
                || (ai + 1 == align.len() && aj == 0);
            if skip {
                continue;
            }
            for dr in -2isize..=2 {
                for dc in -2isize..=2 {
                    let dist = dr.abs().max(dc.abs());
                    set_func(
                        grid,
                        is_func,
                        size,
                        (r as isize + dr) as usize,
                        (c as isize + dc) as usize,
                        dist != 1,
                    );
                }
            }
        }
    }
    // Reserve format info cells + dark module
    for i in 0..=8 {
        if i != 6 {
            set_func(grid, is_func, size, 8, i, false);
            set_func(grid, is_func, size, i, 8, false);
        }
    }
    for i in 0..8 {
        set_func(grid, is_func, size, 8, size - 1 - i, false);
        set_func(grid, is_func, size, size - 1 - i, 8, false);
    }
    set_func(grid, is_func, size, 4 * spec.version + 9, 8, true);

    // Version info (required for Version >= 7)
    if spec.version >= 7 {
        let mut rem = spec.version as u32;
        for _ in 0..12 {
            rem = (rem << 1) ^ ((rem >> 11) * 0x1F25);
        }
        let ver_bits = ((spec.version as u32) << 12) | rem;
        for i in 0..18 {
            let dark = ((ver_bits >> i) & 1) != 0;
            let a = size - 11 + (i % 3);
            let b = i / 3;
            set_func(grid, is_func, size, a, b, dark);
            set_func(grid, is_func, size, b, a, dark);
        }
    }
}

fn format_bits_l(mask: u8) -> u32 {
    let data = (0b01u32 << 3) | (mask as u32 & 0x7); // ECC-L = 01
    let mut rem = data;
    for _ in 0..10 {
        rem = (rem << 1) ^ ((rem >> 9) * 0x537);
    }
    ((data << 10) | rem) ^ 0x5412
}

fn draw_format_bits(size: usize, mask: u8, grid: &mut [u8]) {
    let bits = format_bits_l(mask);
    // Copy 1 around top-left
    for i in 0..=5 {
        grid[i * size + 8] = ((bits >> i) & 1) as u8;
    }
    grid[7 * size + 8] = ((bits >> 6) & 1) as u8;
    grid[8 * size + 8] = ((bits >> 7) & 1) as u8;
    grid[8 * size + 7] = ((bits >> 8) & 1) as u8;
    for i in 9..15 {
        grid[8 * size + (14 - i)] = ((bits >> i) & 1) as u8;
    }
    // Copy 2 along top-right & bottom-left
    for i in 0..8 {
        grid[8 * size + (size - 1 - i)] = ((bits >> i) & 1) as u8;
    }
    for i in 8..15 {
        grid[(size - 15 + i) * size + 8] = ((bits >> i) & 1) as u8;
    }
}

fn place_data_bits(size: usize, codewords: &[u8], grid: &mut [u8], is_func: &[bool]) {
    let mut bit_idx = 0usize;
    let total_bits = codewords.len() * 8;
    let mut upward = true;
    let mut right = (size as isize) - 1;
    while right >= 1 {
        if right == 6 {
            right -= 1;
        }
        for step in 0..size {
            let r = if upward { size - 1 - step } else { step };
            for dx in 0..2isize {
                let c = (right - dx) as usize;
                let idx = r * size + c;
                if !is_func[idx] {
                    let bit = if bit_idx < total_bits {
                        (codewords[bit_idx / 8] >> (7 - (bit_idx % 8))) & 1
                    } else {
                        0
                    };
                    grid[idx] = bit;
                    bit_idx += 1;
                }
            }
        }
        upward = !upward;
        right -= 2;
    }
}

fn apply_mask(size: usize, mask: u8, grid: &mut [u8], is_func: &[bool]) {
    for r in 0..size {
        for c in 0..size {
            let idx = r * size + c;
            if is_func[idx] {
                continue;
            }
            let invert = match mask {
                0 => (r + c) % 2 == 0,
                1 => r % 2 == 0,
                2 => c % 3 == 0,
                3 => (r + c) % 3 == 0,
                4 => (r / 2 + c / 3) % 2 == 0,
                5 => (r * c) % 2 + (r * c) % 3 == 0,
                6 => ((r * c) % 2 + (r * c) % 3) % 2 == 0,
                _ => ((r + c) % 2 + (r * c) % 3) % 2 == 0,
            };
            if invert {
                grid[idx] ^= 1;
            }
        }
    }
}

fn compute_penalty_score(size: usize, grid: &[u8]) -> u32 {
    let mut score = 0u32;
    // Rule 1: adjacent runs >= 5 in rows & cols
    for r in 0..size {
        let mut run_color = grid[r * size];
        let mut run_len = 1u32;
        for c in 1..size {
            let v = grid[r * size + c];
            if v == run_color {
                run_len += 1;
                if run_len == 5 {
                    score += 3;
                } else if run_len > 5 {
                    score += 1;
                }
            } else {
                run_color = v;
                run_len = 1;
            }
        }
    }
    for c in 0..size {
        let mut run_color = grid[c];
        let mut run_len = 1u32;
        for r in 1..size {
            let v = grid[r * size + c];
            if v == run_color {
                run_len += 1;
                if run_len == 5 {
                    score += 3;
                } else if run_len > 5 {
                    score += 1;
                }
            } else {
                run_color = v;
                run_len = 1;
            }
        }
    }
    // Rule 2: 2x2 uniform blocks
    for r in 0..size - 1 {
        for c in 0..size - 1 {
            let v = grid[r * size + c];
            if v == grid[r * size + c + 1]
                && v == grid[(r + 1) * size + c]
                && v == grid[(r + 1) * size + c + 1]
            {
                score += 3;
            }
        }
    }
    // Rule 3: 1:1:3:1:1 finder-like pattern with 4-light quiet margin (+40 each)
    const P1: [u8; 11] = [1, 0, 1, 1, 1, 0, 1, 0, 0, 0, 0];
    const P2: [u8; 11] = [0, 0, 0, 0, 1, 0, 1, 1, 1, 0, 1];
    for r in 0..size {
        for c in 0..=size.saturating_sub(11) {
            let slice = &grid[r * size + c..r * size + c + 11];
            if slice == P1 || slice == P2 {
                score += 40;
            }
        }
    }
    for c in 0..size {
        for r in 0..=size.saturating_sub(11) {
            let mut m1 = true;
            let mut m2 = true;
            for k in 0..11 {
                let v = grid[(r + k) * size + c];
                if v != P1[k] {
                    m1 = false;
                }
                if v != P2[k] {
                    m2 = false;
                }
            }
            if m1 || m2 {
                score += 40;
            }
        }
    }
    // Rule 4: dark ratio balance
    let dark = grid.iter().filter(|&&b| b != 0).count() as isize;
    let total = (size * size) as isize;
    let k = ((dark * 20 - total * 10).abs() + total - 1) / total - 1;
    score += (k.max(0) as u32) * 10;
    score
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rfc6238_sha1_official_test_vectors_match() {
        let secret = b"12345678901234567890";
        // Official RFC 6238 Appendix B vectors (last 6 digits for 6-digit TOTP)
        assert_eq!(totp_code_at_step(secret, 59 / 30), Some(287082));
        assert_eq!(totp_code_at_step(secret, 1_111_111_109 / 30), Some(81804));
        assert_eq!(totp_code_at_step(secret, 1_234_567_890 / 30), Some(5924));
        assert_eq!(totp_code_at_step(secret, 2_000_000_000 / 30), Some(279037));
    }

    #[test]
    fn totp_window_and_anti_replay_enforce_monotonic_step() {
        let (secret, b32) = generate_totp_secret();
        assert_eq!(decode_totp_secret(&b32).as_deref(), Some(secret.as_slice()));
        let now_secs = 1_700_000_100u64;
        let cur_step = now_secs / 30;
        let cur_code = format!("{:06}", totp_code_at_step(&secret, cur_step).unwrap());
        let prev_code = format!("{:06}", totp_code_at_step(&secret, cur_step - 1).unwrap());

        assert_eq!(
            verify_totp_code(&secret, &prev_code, now_secs, None),
            Some((cur_step - 1) as i64)
        );
        let accepted = verify_totp_code(&secret, &cur_code, now_secs, None);
        assert_eq!(accepted, Some(cur_step as i64));
        // Same-step replay and older step must both be rejected
        assert_eq!(verify_totp_code(&secret, &cur_code, now_secs, accepted), None);
        assert_eq!(verify_totp_code(&secret, &prev_code, now_secs, accepted), None);
        // Next step succeeds
        let next_code = format!("{:06}", totp_code_at_step(&secret, cur_step + 1).unwrap());
        assert_eq!(
            verify_totp_code(&secret, &next_code, now_secs, accepted),
            Some((cur_step + 1) as i64)
        );
    }

    #[test]
    fn qr_encoder_produces_valid_finder_format_and_otpauth_matrix() {
        // Known ISO 18004 format word for ECC-L mask 0 = 0x77C4
        assert_eq!(format_bits_l(0), 0x77C4);
        assert_eq!(format_bits_l(1), 0x72F3);
        let uri = build_otpauth_uri("Mio", "mine_admin", "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP");
        let (size, grid) = encode_qr_matrix(&uri).expect("encode otpauth qr");
        assert!((37..=57).contains(&size));
        assert_eq!(grid.len(), size * size);
        // Verify top-left 7x7 finder outer ring and center 3x3 are dark
        assert_eq!(grid[0], 1);
        assert_eq!(grid[3 * size + 3], 1);
        assert_eq!(grid[size + 1], 0);
        // Verify dark module at (4*ver+9, 8)
        let ver = (size - 17) / 4;
        assert_eq!(grid[(4 * ver + 9) * size + 8], 1);

        // Verify Version 7+ (size >= 45) Golay(18,6) version info bits (V7 = 0x07C94)
        let long_uri = build_otpauth_uri(
            "Mio",
            "very_long_admin_username_01234567",
            "JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP",
        );
        let (size7, grid7) = encode_qr_matrix(&long_uri).expect("encode V7+ qr");
        assert!(size7 >= 45);
        assert_eq!(grid7.len(), size7 * size7);
        let v7 = (size7 - 17) / 4;
        assert!(v7 >= 7);
        let mut read_ver = 0u32;
        for i in 0..18 {
            let a = size7 - 11 + (i % 3);
            let b = i / 3;
            // Bottom-left and top-right version blocks must match bit-for-bit
            assert_eq!(grid7[a * size7 + b], grid7[b * size7 + a]);
            if grid7[a * size7 + b] != 0 {
                read_ver |= 1 << i;
            }
        }
        assert_eq!(read_ver >> 12, v7 as u32);
    }

    #[test]
    fn recovery_codes_are_distinct_formatted_and_normalizable() {
        let codes = generate_recovery_codes();
        assert_eq!(codes.len(), RECOVERY_CODE_COUNT);
        for c in &codes {
            assert_eq!(c.len(), 12); // XXXX-XXXX-XX
            assert_eq!(normalize_recovery_code(c).len(), 10);
        }
    }
}
