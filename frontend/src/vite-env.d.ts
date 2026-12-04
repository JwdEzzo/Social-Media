/// <reference types="vite/client" />

interface ImportMetaEnv {
  // Backend API root, e.g. http://localhost:8080/api/instagram (see src/api/config.ts)
  readonly VITE_API_URL?: string;
}

interface ImportMeta {
  readonly env: ImportMetaEnv;
}
