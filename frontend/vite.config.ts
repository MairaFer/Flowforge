import tailwindcss from "@tailwindcss/vite";
import { defineConfig } from "vite";

const proxy = { "/api": "http://127.0.0.1:8080" };

export default defineConfig({
  plugins: [tailwindcss()],
  server: { host: "localhost", proxy },
  preview: { host: "localhost", proxy },
});
