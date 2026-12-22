import type { ReleaseArtifact, ReleaseHistoryEntry, ReleaseManifest, ReleasePlatform } from "../worker/types";

export function releaseFingerprint(
  artifacts: Partial<Record<ReleasePlatform, Pick<ReleaseArtifact, "version" | "sha256">>> | undefined,
): string;

export function buildNextHistory(
  existingManifest: Partial<ReleaseManifest> | null | undefined,
  nextArtifacts: Partial<Record<ReleasePlatform, Partial<ReleaseArtifact>>>,
): ReleaseHistoryEntry[];
