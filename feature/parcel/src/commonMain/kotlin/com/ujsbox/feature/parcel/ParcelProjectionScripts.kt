package com.ujsbox.feature.parcel

/**
 * Evaluate only in the main frame of the matching official entry. No page values cross
 * the bridge. Probes may be repeated after SPA updates without stacking listeners.
 */
object ParcelProjectionScripts {
    private fun entryGuard(url: String): String {
        val address = url.substringAfter("https://").substringBefore('#')
        val host = address.substringBefore('/')
        val hosts = if (host == "pages-fast.m.taobao.com") "['$host','pages.m.taobao.com']" else "['$host']"
        return "(location.protocol==='https:' && !location.port && $hosts.includes(location.hostname)" +
            " && location.pathname==='/" + address.substringAfter('/') + "')"
    }

    private val visibility = """
        function visible(el) {
          if (!el || !el.isConnected || document.hidden) return false;
          for (let n=el; n; n=n.parentElement) {
            const s=getComputedStyle(n);
            if (s.display==='none' || s.visibility!=='visible' || Number(s.opacity)===0) return false;
          }
          const r=el.getBoundingClientRect();
          return r.width>0 && r.height>0 && r.right>0 && r.bottom>0 && r.left<innerWidth && r.top<innerHeight;
        }
        function scanVisible(img) {
          if (!visible(img) || !img.complete || !(img.naturalWidth>0)) return false;
          const r=img.getBoundingClientRect();
          return r.left>=0 && r.top>=0 && r.right<=innerWidth && r.bottom<=innerHeight;
        }
        function first(selector) {
          return Array.from(document.querySelectorAll(selector)).find(visible);
        }
        function auth() {
          if (first('iframe[src*="punish"],iframe[src*="verify"],iframe[src*="baxia"],[id*="baxia"],#nocaptcha,.nc-container,[class*="captcha" i],[class*="slider-verify" i]')) return 'challenge';
          if (first('iframe[src*="login" i],iframe[src*="passport" i],iframe[id*="login" i],input[type=password],input[autocomplete="one-time-code"],input[name="loginId"],form[action*="login" i] input[type=tel],#login-form')) return 'login';
          return '';
        }
        function expiredMarker() {
          return first('[class*="expired" i],[class*="invalid-code" i],[data-status="expired"]');
        }
    """.trimIndent()

    val SCAN_CODE_VISIBILITY_SCRIPT: String = """
        (function(){
          'use strict';
          $visibility
          if (window!==window.top || !(${entryGuard(ParcelWebPolicy.TAOBAO_IDENTITY_URL)} ||
              ${entryGuard(ParcelWebPolicy.CAINIAO_IDENTITY_URL)}) || auth() || expiredMarker()) return 'false';
          return scanVisible(document.querySelector('img[data-ujs-scan="live"]')) ? 'true' : 'false';
        })()
    """.trimIndent()

    fun buildIdentityProbeAndProjectScript(
        source: ParcelIdentitySource, isDark: Boolean, reducedMotion: Boolean,
    ): String {
        val url = when (source) {
            ParcelIdentitySource.TAOBAO -> ParcelWebPolicy.TAOBAO_IDENTITY_URL
            ParcelIdentitySource.CAINIAO -> ParcelWebPolicy.CAINIAO_IDENTITY_URL
        }
        return probe(url, isDark, """
            function expired() {
              return expiredMarker() || label('身份码已失效','身份码已过期','二维码已过期','条形码已过期','已失效，请刷新');
            }
            window.__ujsboxParcelRefresh=function(){
              if (!atEntry() || auth()) return;
              const button=first('button[class*="refresh" i],[role="button"][class*="refresh" i],[aria-label="刷新"],.refresh,.refresh-btn,[class*="refreshIcon"]') ||
                label('刷新','刷新身份码','点击刷新','重新获取');
              if (button && !button.closest('form')) button.click();
            };
            if (expired()) { reset(); return result('expired'); }
            const candidates=document.querySelectorAll(
              'img[class*="barcode" i],img[id*="barcode" i],[class*="barcode" i] img,[class*="bar-code" i] img,'+
              'img[class*="bar-code" i],img[alt*="条形码"],img[alt*="条码"],img[alt*="身份码"],img[alt*="二维码"],'+
              'img[class*="qrcode" i],[class*="qrcode" i] img,[class*="qr-code" i] img,img[class*="qr-code" i],'+
              '[class*="code-img" i] img,img[class*="codeImg" i],img[class*="code-img" i],'+
              '[class*="identity-code" i] img[alt*="码"],[class*="identityCode" i] img[alt*="码"]'
            );
            const img=Array.from(candidates).find(function(el){
              return visible(el) && el.complete && el.naturalWidth>0 && el.getBoundingClientRect().width>=48 &&
                !el.closest('form,[aria-hidden="true"],[class*="promo" i],[class*="banner" i]');
            });
            if (old!==img) reset();
            if (!img) return result('loading');
            style.textContent+=`
              img[data-ujs-scan="live"] {
                box-sizing:border-box !important; object-fit:contain !important;
                background:#ffffff !important; padding:12px !important; border-radius:12px;
                cursor:pointer; filter:none !important; max-width:100% !important;
                transition:${if (reducedMotion) "none" else "transform 180ms ease-out"} !important;
              }
              img[data-ujs-scan="live"][data-ujs-expanded] {
                position:fixed !important; top:50% !important; left:50% !important;
                width:100vh !important; height:100vw !important; max-width:none !important;
                max-height:none !important; margin:0 !important; z-index:2147483646 !important;
                transform:translate(-50%,-50%) rotate(90deg) !important;
              }
              @media (prefers-reduced-motion:reduce) { img[data-ujs-scan] {transition:none !important} }
            `;
            if (!img.hasAttribute('data-ujs-scan')) {
              img.setAttribute('data-ujs-scan','live');
              img.__ujsToggle=function(e) {
                if (!atEntry() || auth() || expired()) return;
                e.preventDefault();
                e.stopPropagation();
                img.toggleAttribute('data-ujs-expanded');
              };
              img.addEventListener('click',img.__ujsToggle,true);
            }
            return result('ready',scanVisible(img),img.hasAttribute('data-ujs-expanded'));
        """)
    }

    fun buildParcelsProbeAndProjectScript(isDark: Boolean): String =
        probe(ParcelWebPolicy.TAOBAO_PARCELS_URL, isDark, """
            style.textContent+=`
              .promo-banner,.advertisement,.download-app-banner,[data-ad-banner],[class*="promoBanner"] {
                display:none !important;
              }
            `;
            const ready=first('[class*="parcel" i],[class*="package" i],[class*="express-card" i],[class*="empty-state" i],[class*="bind-phone" i],input[type="search"]') ||
              label('暂无包裹','添加包裹','查找包裹','绑定手机号','待取件');
            return result(ready ? 'ready' : 'loading');
        """)

    private fun probe(url: String, dark: Boolean, project: String): String = """
        (function(){
          'use strict';
          function result(phase,scan,expanded) {
            return JSON.stringify({phase:phase,scanCodeVisible:!!scan,expanded:!!expanded});
          }
          function atEntry() {return ${entryGuard(url)};}
          if (window!==window.top) return result('loading');
          if (/^(aq|sec)\./i.test(location.hostname) || /punish|verify|baxia/i.test(location.pathname)) return result('challenge');
          if (/^(login|passport)\./i.test(location.hostname) || /login/i.test(location.pathname)) return result('login');
          if (!atEntry() || !document.head || !document.body) return result('loading');
          $visibility
          // Match fixed UI labels only. Never read arbitrary text, input values, image URLs or pixels.
          function label(...labels) {
            const predicate=labels.map(s=>"normalize-space(.)='"+s+"'").join(' or ');
            const nodes=document.evaluate('//*[self::span or self::div or self::p or self::button or self::h1 or self::h2 or self::h3][not(*) and ('+predicate+')]',
              document,null,XPathResult.ORDERED_NODE_SNAPSHOT_TYPE,null);
            for (let i=0; i<nodes.snapshotLength; ++i) {
              const el=nodes.snapshotItem(i);
              if (visible(el)) return el;
            }
          }
          const old=document.querySelector('img[data-ujs-scan="live"]');
          function reset() {
            if (!old) return;
            old.removeEventListener('click',old.__ujsToggle,true);
            old.removeAttribute('data-ujs-expanded');
            old.removeAttribute('data-ujs-scan');
          }
          let style=document.getElementById('ujs-parcel-style');
          const phase=auth();
          if (phase) {
            reset();
            if (style) style.remove();
            if (phase==='login' && first('iframe[src*="login" i],iframe[src*="passport" i]')) {
              const heading=label('您需要登录才能继续访问');
              if (heading && !heading.closest('form,button,a')) heading.hidden=true;
            }
            return result(phase);
          }
          if (!style) {
            style=document.createElement('style');
            style.id='ujs-parcel-style';
            document.head.appendChild(style);
          }
            style.textContent=`
              :root {color-scheme:${if (dark) "dark" else "light"};}
              body { margin:0; background:Canvas !important; color:CanvasText !important; }
              [class*="identity-card" i],[class*="identityCard" i],[class*="parcel-card" i],[class*="package-card" i] {
                background-color:Canvas !important; color:CanvasText !important; border-radius:16px;
              }
            `;
            $project
          })()
      """.trimIndent()

    /**
     * Triggers an in-origin `lib-mtop` identity code request inside the isolated offscreen Taobao WebView
     * when direct HTTP hits WAF/baxia checks. Result is polled via [POLL_SILENT_IDENTITY_SCRIPT].
     */
    val START_SILENT_IDENTITY_EXTRACT_SCRIPT: String = """
        (function(){
          'use strict';
          if (window!==window.top || !/(^|\.)taobao\.com$/i.test(location.hostname)) {
            window.__ujsSilentId = JSON.stringify({status:'error'});
            return 'dispatched';
          }
          window.__ujsSilentId = JSON.stringify({status:'pending'});
          function ensureMtop(cb) {
            if (window.lib && window.lib.mtop) return cb(window.lib.mtop);
            var existing = document.getElementById('ujs-silent-mtop');
            if (existing) {
              var tries = 0;
              var timer = setInterval(function(){
                tries++;
                if (window.lib && window.lib.mtop) { clearInterval(timer); cb(window.lib.mtop); }
                else if (tries > 40) { clearInterval(timer); window.__ujsSilentId = JSON.stringify({status:'error'}); }
              }, 150);
              return;
            }
            var s = document.createElement('script');
            s.id = 'ujs-silent-mtop';
            s.src = 'https://g.alicdn.com/mtb/lib-mtop/2.7.3/mtop.js';
            s.onload = function(){
              if (window.lib && window.lib.mtop) cb(window.lib.mtop);
              else window.__ujsSilentId = JSON.stringify({status:'error'});
            };
            s.onerror = function(){ window.__ujsSilentId = JSON.stringify({status:'error'}); };
            (document.head || document.documentElement).appendChild(s);
          }
          ensureMtop(function(mtop){
            try {
              mtop.config.subDomain = 'm';
              mtop.request({
                api: 'mtop.cainiao.pickup.identity.getIdentityMessage',
                v: '1.0',
                H5Request: true,
                valueType: 'original',
                data: { stationType: 'XY' },
                ext_headers: {
                  miniappSrc: 'ST',
                  asac: '2A24C032ASAUX2BUE25HHF',
                  productType: 'XY',
                  sourceUrl: location.href
                }
              }).then(function(res){
                window.__ujsSilentId = JSON.stringify({status:'ok', payload: res});
              }, function(err){
                window.__ujsSilentId = JSON.stringify({status:'ok', payload: err || {}});
              });
            } catch (e) {
              window.__ujsSilentId = JSON.stringify({status:'error'});
            }
          });
          return 'dispatched';
        })()
    """.trimIndent()

    val POLL_SILENT_IDENTITY_SCRIPT: String = "(function(){return window.__ujsSilentId || '';})()"

    /**
     * Triggers in-origin `lib-mtop` pending parcel queries (including JD stocked at Cainiao stations)
     * inside the isolated offscreen Taobao WebView. Result is polled via [POLL_SILENT_PARCELS_SCRIPT].
     */
    val START_SILENT_PARCELS_EXTRACT_SCRIPT: String = """
        (function(){
          'use strict';
          if (window!==window.top || !/(^|\.)taobao\.com$/i.test(location.hostname)) {
            window.__ujsSilentPkgs = JSON.stringify({status:'error'});
            return 'dispatched';
          }
          window.__ujsSilentPkgs = JSON.stringify({status:'pending'});
          function ensureMtop(cb) {
            if (window.lib && window.lib.mtop) return cb(window.lib.mtop);
            var s = document.getElementById('ujs-silent-mtop');
            if (s) {
              var tries = 0;
              var timer = setInterval(function(){
                tries++;
                if (window.lib && window.lib.mtop) { clearInterval(timer); cb(window.lib.mtop); }
                else if (tries > 40) { clearInterval(timer); window.__ujsSilentPkgs = JSON.stringify({status:'error'}); }
              }, 150);
              return;
            }
            s = document.createElement('script');
            s.id = 'ujs-silent-mtop';
            s.src = 'https://g.alicdn.com/mtb/lib-mtop/2.7.3/mtop.js';
            s.onload = function(){
              if (window.lib && window.lib.mtop) cb(window.lib.mtop);
              else window.__ujsSilentPkgs = JSON.stringify({status:'error'});
            };
            s.onerror = function(){ window.__ujsSilentPkgs = JSON.stringify({status:'error'}); };
            (document.head || document.documentElement).appendChild(s);
          }
          ensureMtop(function(mtop){
            try {
              mtop.config.subDomain = 'm';
              var hdrs = {
                miniappSrc: 'ST',
                asac: '2A24C032ASAUX2BUE25HHF',
                productType: 'XY',
                sourceUrl: location.href
              };
              mtop.request({
                api: 'mtop.cainiao.pickup.plus.queryMultiStaPackages4Xy',
                v: '1.0',
                H5Request: true,
                valueType: 'original',
                data: { productType: 'XY', bizVersion: '5.2', stationType: 'XY', stationCode: '' },
                ext_headers: hdrs
              }).then(function(res){
                window.__ujsSilentPkgs = JSON.stringify({status:'ok', payload: res});
              }, function(primaryErr){
                var retText = JSON.stringify(primaryErr && primaryErr.ret || '');
                if (/SESSION_EXPIRED|RGV587|PUNISH|BAXIA|VALIDATE/i.test(retText)) {
                  window.__ujsSilentPkgs = JSON.stringify({status:'ok', payload: primaryErr || {}});
                  return;
                }
                mtop.request({
                  api: 'mtop.cainiao.pickup.xiaoyuan.queryMultisitePkgs',
                  v: '1.0',
                  H5Request: true,
                  valueType: 'original',
                  data: { pageSize: 50, pageNum: 1, source: 'ST', stationType: 'XY', stVersion: '1.1' },
                  ext_headers: hdrs
                }).then(function(res2){
                  window.__ujsSilentPkgs = JSON.stringify({status:'ok', payload: res2});
                }, function(err2){
                  window.__ujsSilentPkgs = JSON.stringify({status:'ok', payload: err2 || {}});
                });
              });
            } catch (e) {
              window.__ujsSilentPkgs = JSON.stringify({status:'error'});
            }
          });
          return 'dispatched';
        })()
    """.trimIndent()

    val POLL_SILENT_PARCELS_SCRIPT: String = "(function(){return window.__ujsSilentPkgs || '';})()"

    /**
     * Triggers an in-origin `lib-mtop` waybill lookup (`queryMultisiteWaybill`) inside the isolated
     * offscreen Taobao WebView when direct HTTP hits WAF/baxia checks.
     */
    fun buildSilentWaybillExtractScript(rawWaybillNo: String): String {
        val safeWaybill = ParcelWaybillParser.extractWaybillNo(rawWaybillNo)
            .filter { it.isLetterOrDigit() || it == '-' }
            .take(32)
        if (safeWaybill.isEmpty()) {
            return "(function(){window.__ujsSilentWaybill = JSON.stringify({status:'error'}); return 'dispatched';})()"
        }
        return """
            (function(){
              'use strict';
              if (window!==window.top || !/(^|\.)taobao\.com$/i.test(location.hostname)) {
                window.__ujsSilentWaybill = JSON.stringify({status:'error'});
                return 'dispatched';
              }
              window.__ujsSilentWaybill = JSON.stringify({status:'pending'});
              function ensureMtop(cb) {
                if (window.lib && window.lib.mtop) return cb(window.lib.mtop);
                var s = document.getElementById('ujs-silent-mtop');
                if (s) {
                  var tries = 0;
                  var timer = setInterval(function(){
                    tries++;
                    if (window.lib && window.lib.mtop) { clearInterval(timer); cb(window.lib.mtop); }
                    else if (tries > 40) { clearInterval(timer); window.__ujsSilentWaybill = JSON.stringify({status:'error'}); }
                  }, 150);
                  return;
                }
                s = document.createElement('script');
                s.id = 'ujs-silent-mtop';
                s.src = 'https://g.alicdn.com/mtb/lib-mtop/2.7.3/mtop.js';
                s.onload = function(){
                  if (window.lib && window.lib.mtop) cb(window.lib.mtop);
                  else window.__ujsSilentWaybill = JSON.stringify({status:'error'});
                };
                s.onerror = function(){ window.__ujsSilentWaybill = JSON.stringify({status:'error'}); };
                (document.head || document.documentElement).appendChild(s);
              }
              ensureMtop(function(mtop){
                try {
                  mtop.config.subDomain = 'm';
                  mtop.request({
                    api: 'mtop.cainiao.pickup.xiaoyuan.queryMultisiteWaybill',
                    v: '1.0',
                    H5Request: true,
                    valueType: 'original',
                    data: {
                      searchTypes: '["03"]',
                      searchValue: '$safeWaybill',
                      source: 'XY',
                      stationType: 'XY',
                      stVersion: '1.1',
                      searchFrom: 'SY',
                      bizVersion: '4.0',
                      terminal: 'ST'
                    },
                    ext_headers: {
                      miniappSrc: 'ST',
                      asac: '2A24C032ASAUX2BUE25HHF',
                      productType: 'XY',
                      sourceUrl: location.href
                    }
                  }).then(function(res){
                    window.__ujsSilentWaybill = JSON.stringify({status:'ok', payload: res});
                  }, function(err){
                    window.__ujsSilentWaybill = JSON.stringify({status:'ok', payload: err || {}});
                  });
                } catch (e) {
                  window.__ujsSilentWaybill = JSON.stringify({status:'error'});
                }
              });
              return 'dispatched';
            })()
        """.trimIndent()
    }

    val POLL_SILENT_WAYBILL_SCRIPT: String = "(function(){return window.__ujsSilentWaybill || '';})()"
}
