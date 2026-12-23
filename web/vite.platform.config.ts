import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import { readdirSync, readFileSync } from "node:fs";

/** 新平台独立入口和产物；不改写旧档案 dist，也不代理到旧业务服务。 */
export default defineConfig({
  plugins: [vue(), {
    name: "ims-pdfjs-resources",
    // PDF.js 按固定文件名读取字符映射、字体及解码器，保留包内相对路径与许可证。
    generateBundle() {
      // 党务编辑器及其运行时依赖的许可说明与静态网页一起交付。
      const editorPackages = ["quill", "quill-delta", "parchment", "fast-diff", "eventemitter3", "lodash.clonedeep", "lodash.isequal"];
      this.emitFile({
        type: "asset",
        fileName: "assets/party-editor/LICENSE.txt",
        source: editorPackages.map(name => name + "\n" + readFileSync("node_modules/" + name + "/LICENSE", "utf8")).join("\n\n"),
      });
      this.emitFile({ type: "asset", fileName: "assets/pdfjs/LICENSE", source: readFileSync("node_modules/pdfjs-dist/LICENSE") });
      for (const dir of ["cmaps", "standard_fonts", "wasm", "iccs"]) {
        for (const name of readdirSync(`node_modules/pdfjs-dist/${dir}`)) {
          this.emitFile({ type: "asset", fileName: `assets/pdfjs/${dir}/${name}`,
            source: readFileSync(`node_modules/pdfjs-dist/${dir}/${name}`) });
        }
      }
    },
  }],
  server: {
    host: "127.0.0.1",
    port: 5176,
    strictPort: true,
    // 本机后端使用独立自签证书；实际运行通过后端 HTTPS 同源访问。
    proxy: { "/api/v1": { target: "https://127.0.0.1:18443", secure: false } },
  },
  build: {
    outDir: "dist-platform",
    sourcemap: false,
    rolldownOptions: { input: ["platform.html", "platform-print.html"] },
  },
});
