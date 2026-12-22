export declare const MIME_TYPES: Readonly<Record<string, string>>;
export declare function mimeFor(filePath: string): string;
export declare function assetHash(buffer: Uint8Array, mime: string): string;
export declare function buildStaticHeaders(): string;
