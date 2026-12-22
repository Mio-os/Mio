const MAX_HISTORY_ENTRIES = 15;

export function releaseFingerprint(artifacts) {
  return ["windows", "android"]
    .map((platform) => {
      const item = artifacts?.[platform];
      return item ? `${platform}:${item.version}:${item.sha256}` : `${platform}:none`;
    })
    .join("|");
}

/**
 * 将即将被替换的线上旧版本自动归档进 history（按产物指纹去重，最多保留 15 条）。
 */
export function buildNextHistory(existingManifest, nextArtifacts) {
  const previousHistory = Array.isArray(existingManifest?.history)
    ? existingManifest.history.filter(
        (entry) => entry && typeof entry === "object" && entry.id && entry.artifacts && Object.keys(entry.artifacts).length > 0,
      )
    : [];

  const prevArtifacts = existingManifest?.artifacts;
  const hasPrevArtifacts = prevArtifacts && Object.keys(prevArtifacts).length > 0;
  const nextFp = releaseFingerprint(nextArtifacts);

  const merged = [];
  const seenFingerprints = new Set([nextFp]);

  if (hasPrevArtifacts) {
    const prevFp = releaseFingerprint(prevArtifacts);
    if (!seenFingerprints.has(prevFp)) {
      seenFingerprints.add(prevFp);
      merged.push({
        id: existingManifest.updatedAt || new Date().toISOString(),
        publishedAt: existingManifest.updatedAt || new Date().toISOString(),
        channel: existingManifest.channel === "stable" ? "stable" : "beta",
        highlights: Array.isArray(existingManifest.highlights) ? existingManifest.highlights : [],
        artifacts: prevArtifacts,
      });
    }
  }

  for (const item of previousHistory) {
    const fp = releaseFingerprint(item.artifacts);
    if (seenFingerprints.has(fp)) continue;
    seenFingerprints.add(fp);
    merged.push(item);
    if (merged.length >= MAX_HISTORY_ENTRIES) break;
  }

  return merged.slice(0, MAX_HISTORY_ENTRIES);
}
