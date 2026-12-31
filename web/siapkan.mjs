// Menyalin pustaka LiveKit ke public/ supaya halaman nonton tidak bergantung pada CDN.
import { copyFile, mkdir } from 'node:fs/promises'

await mkdir('public/vendor', { recursive: true })
await copyFile('node_modules/livekit-client/dist/livekit-client.esm.mjs', 'public/vendor/livekit-client.esm.mjs')
