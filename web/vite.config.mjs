import { defineConfig } from "vite";

export default defineConfig({
  base: "./",
  build: {
    // Target Safari versions capable of the tested media pipeline.
    target: "safari18",
    modulePreload: false,
    assetsInlineLimit: 0,
  },
});
