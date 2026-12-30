(() => {
  if (window !== window.top) return
  const documentId = Array.from(crypto.getRandomValues(new Uint32Array(4))).join('-')
  const replies = new Map()
  let port, timer, retries = 0, active = true
  const schedule = () => {
    if (!active || timer || retries >= 9) return
    timer = setTimeout(() => {
      timer = null
      connect()
    }, Math.min(800, 50 * 2 ** retries++))
  }
  const lost = channel => {
    if (port !== channel) return
    port = null
    schedule()
  }
  const send = data => {
    const channel = port
    if (!channel) return
    try {
      channel.postMessage({...data, documentId, url: location.href})
    } catch {
      lost(channel)
    }
  }
  Object.defineProperty(globalThis, "__viumForm", {value: data => send({form:data})})
  const connect = () => {
    if (!active || port) return
    try {
      port = browser.runtime.connectNative("vium")
    } catch {
      schedule()
      return
    }
    const channel = port
    channel.onDisconnect.addListener(() => lost(channel))
    channel.onMessage.addListener(message => {
      if (channel !== port || message.documentId !== documentId) return
      retries = 0
      if (message.ack !== undefined) {
        replies.delete(message.ack)
        return
      }
      if (message.url !== location.href || typeof message.script !== "string") return
      if (!replies.has(message.id)) {
        let value = "null"
        try {
          value = JSON.stringify((0, eval)(message.script)) ?? "null"
        } catch {}
        if (replies.size >= 32) replies.delete(replies.keys().next().value)
        replies.set(message.id, value.length <= 64000 ? value : "null")
      }
      send({id:message.id, value:replies.get(message.id)})
    })
    send({ready:true})
  }
  window.addEventListener("pageshow", () => {
    active = true
    retries = 0
    connect()
  })
  window.addEventListener("pagehide", () => {
    active = false
    clearTimeout(timer)
    timer = null
    replies.clear()
    const channel = port
    port = null
    channel?.disconnect()
  })
  connect()
})()
