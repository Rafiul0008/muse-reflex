(function(){
  let enabled = true;
  try {
    browser.runtime.sendMessage({type:"adblock_state_query"}, r => {
      if (r) enabled = !!r.on;
      if (enabled) start();
    });
  } catch(e) { start(); }

  const CSS = [
    ".ytp-ad-module,.ytp-ad-overlay-container,.ytp-ad-text-overlay,",
    ".ytp-ad-player-overlay,.ytp-ad-player-overlay-instream-info,",
    "ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,",
    "ytd-display-ad-renderer,ytd-promoted-sparkles-web-renderer,",
    "ytd-promoted-video-renderer,ytd-compact-promoted-video-renderer,",
    "#player-ads,#masthead-ad,ytd-banner-promo-renderer,",
    "ytd-statement-banner-renderer,.ytd-mealbar-promo-renderer,",
    "ins.adsbygoogle,.adsbygoogle,[id^='google_ads_'],[id^='div-gpt-ad'],",
    "iframe[src*='doubleclick'],iframe[src*='googlesyndication'],",
    "iframe[src*='amazon-adsystem'],.ad-container,.ad-wrapper,",
    ".advertisement,.ad-banner,.banner-ad,[class*='ad-slot'],",
    "[data-ad-slot],[data-ad-client],.taboola,.outbrain,",
    "#taboola-below-article-thumbnails,.OUTBRAIN,.trc_related_container",
    "{display:none!important;visibility:hidden!important;height:0!important;min-height:0!important;}"
  ].join("");

  function start(){
    try {
      const st = document.createElement("style");
      st.id = "reflex-adblock-css";
      st.textContent = CSS;
      (document.head || document.documentElement).appendChild(st);
    } catch(e){}
    // YouTube safety net: if an ad still starts (server-stitched), hide its
    // overlay and click Skip the moment it is offered.
    setInterval(() => {
      if (!enabled) return;
      try {
        if (!/youtube\.com/.test(location.hostname)) return;
        const skip = document.querySelector(
          ".ytp-ad-skip-button,.ytp-skip-ad-button,.ytp-ad-skip-button-modern");
        if (skip) skip.click();
        const player = document.querySelector(".html5-video-player");
        if (player && player.classList.contains("ad-showing")) {
          const v = player.querySelector("video");
          if (v && isFinite(v.duration) && v.duration > 0 && v.duration < 180) {
            v.muted = true;
            if (v.currentTime < v.duration - 0.1) v.currentTime = v.duration - 0.1;
          }
        }
      } catch(e){}
    }, 400);
  }
})();
