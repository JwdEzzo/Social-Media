// Vite inlines VITE_* at build time, so a Docker image keeps the address it was built
// with. `||`, not `??`: an unset Docker build arg arrives as "", which must fall back too.
export const API_BASE_URL =
  import.meta.env.VITE_API_URL || "http://localhost:8080/api/instagram";
