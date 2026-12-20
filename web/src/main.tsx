import { createRoot } from 'react-dom/client'
import { loadPromptLibrary } from './ai/promptLibrary'
import { App } from './App'
import * as store from './store'
import { startAutoSync } from './sync/drive'
import { loadSharedLists } from './sync/sharedLists'
import { startReminders } from './reminders'
import { startPower } from './power'
import { listenForExtensionClips, startExpiryWatcher } from './ui/capture'
import './styles.css'
import './polish.css'

createRoot(document.getElementById('root')!).render(<App />)
listenForExtensionClips()

store.init().then(async () => {
  await loadSharedLists()
  loadPromptLibrary()
  startAutoSync()
  void startReminders()
  void startPower()
  startExpiryWatcher()
}).catch((e) => {
  console.error(e)
  document.getElementById('root')!.innerHTML =
    '<div style="padding:24px;font-family:sans-serif"><h2>MyKeep couldn\'t open its storage</h2><p>Private browsing can block it. Try a normal window.</p></div>'
})

if ('serviceWorker' in navigator && import.meta.env.PROD) {
  window.addEventListener('load', () => { navigator.serviceWorker.register(`${import.meta.env.BASE_URL}sw.js`).catch(() => undefined) })
}
