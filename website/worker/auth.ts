import { type WorkerEnv, jsonResponse } from "./types";

export async function verifyBearerToken(
  request: Request,
  env: WorkerEnv,
): Promise<Response | null> {
  const expected = env.RELEASE_PUBLISH_TOKEN;
  if (!expected || expected.length < 24) {
    return jsonResponse(
      { error: "SERVICE_UNAVAILABLE", message: "管理密钥未配置，拒绝访问" },
      503,
    );
  }

  const auth = request.headers.get("Authorization") || "";
  if (!auth.startsWith("Bearer ")) {
    return jsonResponse({ error: "UNAUTHORIZED", message: "缺少 Bearer 鉴权凭证" }, 401);
  }
  const provided = auth.slice("Bearer ".length).trim();
  if (!provided) {
    return jsonResponse({ error: "UNAUTHORIZED", message: "鉴权凭证为空" }, 401);
  }

  const encoder = new TextEncoder();
  const [providedHash, expectedHash] = await Promise.all([
    crypto.subtle.digest("SHA-256", encoder.encode(provided)),
    crypto.subtle.digest("SHA-256", encoder.encode(expected)),
  ]);

  const subtleWithTiming = crypto.subtle as SubtleCrypto & {
    timingSafeEqual?: (a: ArrayBufferView | ArrayBuffer, b: ArrayBufferView | ArrayBuffer) => boolean;
  };
  let equal = false;
  if (typeof subtleWithTiming.timingSafeEqual === "function") {
    equal = subtleWithTiming.timingSafeEqual(providedHash, expectedHash);
  } else {
    const a = new Uint8Array(providedHash);
    const b = new Uint8Array(expectedHash);
    let diff = a.length ^ b.length;
    for (let i = 0; i < a.length; i += 1) {
      diff |= a[i] ^ b[i];
    }
    equal = diff === 0;
  }

  if (!equal) {
    return jsonResponse({ error: "UNAUTHORIZED", message: "鉴权凭证无效" }, 401);
  }
  return null;
}
