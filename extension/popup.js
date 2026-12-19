for (const id of ['clip', 'screenshot', 'sidepanel']) {
  document.getElementById(id).addEventListener('click', async () => {
    await chrome.runtime.sendMessage({ type: id })
    window.close()
  })
}
