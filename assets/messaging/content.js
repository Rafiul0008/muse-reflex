(function(){
  let port;
  try { port = browser.runtime.connectNative("reflex"); } catch(e) { return; }
  function extract(sel){
    const out = {type:"page_text", url: location.href, title: document.title, ts: Date.now()};
    try {
      const words = Array.from(document.querySelectorAll("#words .word, .word"));
      if (words.length) out.words = words.map(w => w.textContent.trim()).filter(Boolean);
      const active = document.querySelector("#words .word.active, .word.active");
      if (active) out.active_word = active.textContent.trim();
      if (sel) {
        out.selector_text = Array.from(document.querySelectorAll(sel))
          .map(e => (e.innerText||e.textContent||"").trim()).filter(Boolean);
      }
      out.text = (document.body ? (document.body.innerText||"") : "").slice(0, 60000);
    } catch(e) { out.error = String(e); }
    return out;
  }
  port.onMessage.addListener(msg => {
    if (msg && msg.type === "extract") {
      try { port.postMessage(extract(msg.selector || "")); } catch(e) {}
    }
  });
  try { port.postMessage({type:"ready", url: location.href}); } catch(e) {}
})();
