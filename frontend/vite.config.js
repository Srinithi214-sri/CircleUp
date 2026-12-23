import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Port 5173 is one of the two addresses the API gateway allows (allow_origins in api-gateway/apisix.yaml).
// strictPort: fail instead of moving to 5174, which the gateway would block.
export default defineConfig({
  plugins: [react()],
  server: { port: 5173, strictPort: true },
});
