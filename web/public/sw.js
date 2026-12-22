// Offline support: the app shell and its assets are cached; everything else goes to the network.
// The build (vite.config.ts) fills in the version and the list of files to cache on install, so
// the installed app opens offline on first launch, not only after each file was fetched once.
const CACHE = 'mykeep-v1'
const PRECACHE = []
self.addEventListener('install', (e) => {
  self.skipWaiting()
  e.waitUntil(
    caches.open(CACHE).then(async (c) => {
      // Bypass the browser's HTTP cache (GitHub Pages sends max-age=600) so the new SW never
      // caches a stale index.html that points at deleted JS/CSS hashes from the previous release.
      const shell = await fetch(new Request('./', { cache: 'no-cache' }))
      if (shell.ok) await c.put('./', shell)
      await c.addAll(PRECACHE)
    }).catch(() => undefined),
  )
})
// Old app caches go; the share inbox ('mykeep-share') stays, or a share arriving during an update is lost.
self.addEventListener('activate', (e) => {
  e.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE && k !== 'mykeep-share').map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  )
})
self.addEventListener('fetch', (e) => {
  const req = e.request
  const url = new URL(req.url)
  // Share target: files and text shared to the installed app are kept until the app reads them.
  if (req.method === 'POST' && url.origin === self.location.origin && url.pathname.endsWith('/share-target')) {
    e.respondWith(receiveShare(req))
    return
  }
  if (req.method !== 'GET' || url.origin !== self.location.origin) return
  // Plain pages next to the app (privacy.html, terms.html) are just fetched: they must never
  // replace the cached app shell.
  if (req.mode === 'navigate' && /\.html$/.test(url.pathname) && !url.pathname.endsWith('/index.html')) return
  if (req.mode === 'navigate') {
    // Network first with cache:'no-cache' (revalidates ETag, ignoring GitHub Pages' 10-min max-age)
    // so a new release's index.html always matches its hashed JS chunks immediately on reload.
    e.respondWith(
      fetch(new Request(req.url, { cache: 'no-cache' }))
        .then((res) => {
          if (res.ok) {
            const copy = res.clone()
            caches.open(CACHE).then((c) => c.put('./', copy))
          }
          return res
        })
        .catch(() => caches.match('./')),
    )
    return
  }
  e.respondWith(caches.match(req).then((hit) => hit || fetch(req).then((res) => {
    const ct = res.headers.get('content-type') || ''
    if (res.ok && !ct.includes('text/html') && (url.pathname.includes('/assets/') || url.pathname.includes('/fonts/') || /\.(png|jpg|webmanifest)$/.test(url.pathname))) {
      const copy = res.clone()
      caches.open(CACHE).then((c) => c.put(req, copy))
    }
    return res
  })))
})

// Reminder notifications: tapping opens the note; Snooze buttons go to an open MyKeep tab, or open
// one that applies the snooze when it starts.
self.addEventListener('notificationclick', (e) => {
  const n = e.notification
  const data = n.data || {}
  n.close()
  if (!data.noteId) return
  const action = e.action || 'open'
  e.waitUntil(self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((clients) => {
    const client = clients[0]
    if (client) {
      client.postMessage({ type: 'mykeep-notification', noteId: data.noteId, action })
      return action === 'open' && 'focus' in client ? client.focus() : undefined
    }
    const snooze = action.startsWith('snooze:') ? '&snooze=' + action.slice(7) : ''
    return self.clients.openWindow((data.url || './') + snooze)
  }))
})

async function receiveShare(req) {
  try {
    const form = await req.formData()
    const cache = await caches.open('mykeep-share')
    for (const k of await cache.keys()) await cache.delete(k)
    const files = []
    let i = 0
    for (const f of form.getAll('files')) {
      if (!(f instanceof File) || f.size === 0) continue
      const key = 'shared/file-' + i++
      await cache.put(key, new Response(f, { headers: { 'Content-Type': f.type || 'application/octet-stream' } }))
      files.push({ key, name: f.name || 'shared file', type: f.type || '' })
    }
    const meta = { title: form.get('title') || '', text: form.get('text') || '', url: form.get('url') || '', files }
    await cache.put('shared/meta', new Response(JSON.stringify(meta), { headers: { 'Content-Type': 'application/json' } }))
  } catch (err) { /* the app opens anyway */ }
  return Response.redirect(new URL('./?shared=1', self.registration.scope).href, 303)
}
