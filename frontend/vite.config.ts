/// <reference types="vitest/config" />
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import path from "path";
import tailwindcss from "@tailwindcss/vite";

// https://vite.dev/config/
export default defineConfig({
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "./src"),
      src: path.resolve(__dirname, "./src"),
    },
  },
  test: {
    // Component, page and hook test files opt into jsdom with a
    // `// @vitest-environment jsdom` docblock; everything else runs in node.
    environment: "node",
    setupFiles: ["./src/tests/setup.ts"],
  },
});
