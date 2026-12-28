(function(){
  let enabled = true;
  let blocked = 0;
  let port = null;
  try {
    port = browser.runtime.connectNative("reflex");
    port.onMessage.addListener(m => {
      if (m && m.type === "adblock_state") enabled = !!m.on;
    });
    port.postMessage({type:"adblock_query"});
  } catch(e) {}

  // Known ad / tracker hosts (Brave-Shields-style: cancel before load).
  const HOSTS = [
    "doubleclick.net","googlesyndication.com","googleadservices.com",
    "google-analytics.com","googletagmanager.com","googletagservices.com",
    "pagead2.googlesyndication.com","adservice.google.com",
    "amazon-adsystem.com","adsystem.amazon.com","aax.amazon-adsystem.com",
    "facebook.net","connect.facebook.net","analytics.twitter.com",
    "ads-twitter.com","static.ads-twitter.com","ads.linkedin.com",
    "snap.licdn.com","bat.bing.com","ads.yahoo.com","advertising.yahoo.com",
    "criteo.com","criteo.net","taboola.com","outbrain.com","mgid.com",
    "adnxs.com","adsrvr.org","rubiconproject.com","pubmatic.com",
    "openx.net","smartadserver.com","adform.net","yieldmo.com",
    "sharethrough.com","triplelift.com","33across.com","indexww.com",
    "casalemedia.com","contextweb.com","lijit.com","sovrn.com",
    "quantserve.com","scorecardresearch.com","moatads.com","adsafeprotected.com",
    "doubleverify.com","integralads.com","hotjar.com","fullstory.com",
    "mixpanel.com","segment.io","segment.com","amplitude.com","heap.io",
    "clarity.ms","mouseflow.com","luckyorange.com","crazyegg.com",
    "popads.net","popcash.net","propellerads.com","adsterra.com",
    "exoclick.com","juicyads.com","trafficjunky.net","hilltopads.net",
    "adcash.com","clickadu.com","pushground.com","richpush.co",
    "inmobi.com","mopub.com","applovin.com","unityads.unity3d.com",
    "vungle.com","chartboost.com","ironsrc.com","supersonicads.com",
    "tapjoy.com","adcolony.com","smaato.net","fyber.com",
    "zedo.com","adtech.de","advertising.com","atdmt.com","2mdn.net",
    "fls.doubleclick.net","stats.g.doubleclick.net",
    "securepubads.g.doubleclick.net","pubads.g.doubleclick.net",
    "tpc.googlesyndication.com","pagead.googlesyndication.com",
    "partner.googleadservices.com","www.googleadservices.com",
    "ads.google.com","ad.doubleclick.net","cm.g.doubleclick.net",
    "bid.g.doubleclick.net","googleads.g.doubleclick.net",
    "adservice.google.co.in","adservice.google.co.uk",
    "fundingchoicesmessages.google.com","ep1.adtrafficquality.google",
    "ep2.adtrafficquality.google","adtrafficquality.google",
    "innovid.com","spotxchange.com","spotx.tv","springserve.com",
    "teads.tv","teads.com","undertone.com","yieldlab.net",
    "stg.smartadserver.com","b.smartadserver.com","ww381.smartadserver.com",
    "media.net","contextual.media.net","qsearch.media.net",
    "revcontent.com","content.ad","zergnet.com","dianomi.com",
    "nativo.com","sharethrough.com","plista.com","ligatus.com"
  ];
  // URL patterns: YouTube ad endpoints + generic ad paths. Kept narrow so
  // real video (googlevideo.com/videoplayback) is never touched.
  const PATTERNS = [
    /youtube\.com\/pagead\//, /youtube\.com\/api\/stats\/ads/,
    /youtube\.com\/ptracking/, /youtube\.com\/get_midroll_info/,
    /youtube\.com\/api\/stats\/qoe\?.*adformat/,
    /googlevideo\.com\/.*[?&]adformat=/,
    /\/pagead\//, /\/ads\?/, /\/adserver\//, /\/ad-delivery\//,
    /\/gampad\//, /\/pubads\//, /\/prebid/, /\/header-bidding/,
    /\/banner_ad/, /\/ad_banner/, /\/sponsored\//
  ];
  function hostBlocked(host){
    for (const h of HOSTS) if (host === h || host.endsWith("." + h)) return true;
    return false;
  }
  browser.webRequest.onBeforeRequest.addListener(
    function(details){
      if (!enabled) return {};
      let u;
      try { u = new URL(details.url); } catch(e){ return {}; }
      if (hostBlocked(u.hostname)) { blocked++; return {cancel:true}; }
      for (const p of PATTERNS) if (p.test(details.url)) { blocked++; return {cancel:true}; }
      return {};
    },
    {urls:["<all_urls>"]},
    ["blocking"]
  );
  browser.runtime.onMessage.addListener((msg, sender, sendResponse) => {
    if (msg && msg.type === "adblock_state_query") sendResponse({on:enabled, blocked:blocked});
  });
})();
