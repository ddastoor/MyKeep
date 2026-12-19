// MyKeep clipper (Chrome, Edge and other Chromium browsers). Clips go to MyKeep for the web,
// which saves them and syncs them to the phone through Google Drive like any other note.
const APP = 'https://ddastoor.github.io/MyKeep/'

chrome.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.create({ id: 'page', title: 'Save page to MyKeep', contexts: ['page'] })
  chrome.contextMenus.create({ id: 'selection', title: 'Save selection to MyKeep', contexts: ['selection'] })
  chrome.contextMenus.create({ id: 'link', title: 'Save link to MyKeep', contexts: ['link'] })
  chrome.contextMenus.create({ id: 'image', title: 'Save image link to MyKeep', contexts: ['image'] })
  chrome.contextMenus.create({ id: 'screenshot', title: 'Save a screenshot to MyKeep', contexts: ['page', 'selection', 'image', 'link'] })
})

/** Opens MyKeep with ?clip=1&title=&url=&text=, the same handoff the bookmarklet uses. */
function clipUrl({ title = '', url = '', text = '' }) {
  const p = new URLSearchParams({ clip: '1', title, url })
  if (text) p.set('text', text.slice(0, 6000))
  return `${APP}?${p.toString()}`
}

async function selectedText(tabId) {
  try {
    const [r] = await chrome.scripting.executeScript({ target: { tabId }, func: () => String(getSelection() || '') })
    return r?.result || ''
  } catch { return '' }
}

async function clip(tab, info = {}) {
  let text = info.selectionText || ''
  if (!text && !info.linkUrl && !info.srcUrl && tab?.id != null) text = await selectedText(tab.id)
  const url = info.linkUrl || info.srcUrl || tab?.url || ''
  const title = info.linkUrl ? (info.linkText || info.linkUrl) : info.srcUrl ? `Image from ${tab?.title || 'a page'}` : tab?.title || ''
  await chrome.tabs.create({ url: clipUrl({ title, url, text: info.linkUrl ? '' : text }) })
}

/** Screenshot of the visible part of the page, posted into a new MyKeep tab once it has loaded. */
async function screenshot(tab) {
  const dataUrl = await chrome.tabs.captureVisibleTab(tab.windowId, { format: 'png' })
  const app = await chrome.tabs.create({ url: `${APP}#/notes` })
  const onUpdated = async (id, change) => {
    if (id !== app.id || change.status !== 'complete') return
    chrome.tabs.onUpdated.removeListener(onUpdated)
    await chrome.scripting.executeScript({
      target: { tabId: app.id },
      world: 'MAIN',
      args: [dataUrl, tab.title || 'Screenshot', tab.url || ''],
      func: (dataUrl, title, url) => { window.postMessage({ type: 'mykeep-clip-image', dataUrl, title, url }, location.origin) },
    })
  }
  chrome.tabs.onUpdated.addListener(onUpdated)
}

chrome.contextMenus.onClicked.addListener((info, tab) => {
  if (info.menuItemId === 'screenshot') void screenshot(tab)
  else void clip(tab, info)
})

chrome.commands.onCommand.addListener(async (command, tab) => {
  tab = tab || (await chrome.tabs.query({ active: true, currentWindow: true }))[0]
  if (!tab) return
  if (command === 'clip-screenshot') void screenshot(tab)
  else void clip(tab)
})

chrome.runtime.onMessage.addListener((msg, _sender, reply) => {
  void (async () => {
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true })
    if (msg?.type === 'clip') await clip(tab)
    else if (msg?.type === 'screenshot') await screenshot(tab)
    else if (msg?.type === 'sidepanel' && tab) await chrome.sidePanel.open({ windowId: tab.windowId })
    reply(true)
  })()
  return true
})
