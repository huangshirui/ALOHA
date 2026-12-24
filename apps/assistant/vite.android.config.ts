import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// Same Assistant source, packaged locally; no browser service worker or
// authenticated HTML cache in the Android container.
export default defineConfig({
  plugins: [vue()],
  build: { outDir: 'dist-android' },
})
