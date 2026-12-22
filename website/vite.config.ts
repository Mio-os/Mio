import { defineConfig } from "vite";

function pagePath(relativePath: string): string {
  const url = new URL(relativePath, import.meta.url);
  // Windows file URL pathname starts with "/D:/..." — strip leading slash before drive letter
  return decodeURIComponent(url.pathname).replace(/^\/([A-Za-z]:\/)/, "$1");
}

export default defineConfig({
  build: {
    outDir: "dist",
    emptyOutDir: true,
    target: "es2022",
    sourcemap: false,
    rollupOptions: {
      input: {
        main: pagePath("./index.html"),
        guide: pagePath("./guide/index.html"),
        changelog: pagePath("./changelog/index.html"),
        privacy: pagePath("./privacy/index.html"),
        notFound: pagePath("./404.html"),
      },
    },
  },
  server: {
    port: 4321,
    strictPort: false,
  },
});
