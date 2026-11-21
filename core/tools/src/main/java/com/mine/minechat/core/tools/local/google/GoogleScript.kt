package com.mine.minechat.core.tools.local.google

import com.mine.minechat.core.tools.local.webgrab.WebGrabScript

// 谷歌抽取脚本（JS 源码拼装，纯字符串）——选择器漂移的唯一隔离点（方案 D4）。
// 全部产出 JSON 单串进 __dshBuf，走 WebGrab 分块读回；结构化零命中时带 raw 页面片段兜底（D6）。
// 选择器初稿按桌面 SERP 形态（照搬源项目已验证链）+ 手机版兜底链；终稿待 T0 真机取证修正。
internal object GoogleScript {

    // 通用包装：producer = 一段「return JSON.stringify(out)」的函数体。
    private fun wrap(producer: String): String =
        "try{" + WebGrabScript.BUF + "=String((function(){" + producer + "})());}" +
            "catch(e){" + WebGrabScript.BUF + "='';}" + WebGrabScript.LEN_TAIL

    // SERP / 新闻共用骨架（tbm=nws 的容器类名并进主选择器；source/time 字段仅新闻页有值）。
    fun serp(num: Int): String = wrap(
        """
        var out={results:[],raw:''};
        var containers=document.querySelectorAll('div#search div.g, div#search div.SoaBEf, div#search div[data-sokranx-template], div#rso div.g');
        for(var i=0;i<containers.length;i++){
          if(out.results.length>=$num)break;
          var el=containers[i];
          var linkEl=el.querySelector('a[href^="http"]');
          var titleEl=el.querySelector('h3, div[role="heading"]');
          if(!linkEl||!titleEl)continue;
          var snipEl=el.querySelector('div[data-sncf], div.VwiC3b, span.aCOpRe, div[style*="-webkit-line-clamp"], .GI74Re, .Y3v8qd');
          var srcEl=el.querySelector('.NUnG9d, .CEMjEf, .UPmit');
          var timeEl=el.querySelector('.OSrXXb, .WG9SHc, .ZE0LJd span, time');
          out.results.push({
            title:titleEl.innerText.trim(),
            url:linkEl.href,
            snippet:snipEl?snipEl.innerText.trim():'',
            source:srcEl?srcEl.innerText.trim():'',
            time:timeEl?timeEl.innerText.trim():''
          });
        }
        if(out.results.length===0){
          var allLinks=document.querySelectorAll('div#search a[href^="http"], #rso a[href^="http"], #ires a[href^="http"]');
          for(var j=0;j<allLinks.length;j++){
            if(out.results.length>=$num)break;
            var a=allLinks[j];
            var h=a.querySelector('h3')||a.querySelector('div[role="heading"]');
            if(!h)continue;
            var parent=a.closest? a.closest('div.g'):null;
            var s2=parent?parent.querySelector('div[data-sncf], div.VwiC3b, span.aCOpRe'):null;
            out.results.push({title:h.innerText.trim(),url:a.href,snippet:s2?s2.innerText.trim():'',source:'',time:''});
          }
        }
        if(out.results.length===0){
          var main=document.querySelector('div#search, #rso, [role="main"], body');
          if(main)out.raw=(main.innerText||'').substring(0,600);
        }
        return JSON.stringify(out);
        """.trimIndent(),
    )

    // 图搜：imgres 链接的 imgurl 参数为原图直链，img.src 为缩略图。
    fun images(num: Int): String = wrap(
        """
        var out={results:[],raw:''};
        var links=document.querySelectorAll('div[data-id] a[href^="/imgres"], a[href^="/imgres"]');
        for(var i=0;i<links.length;i++){
          if(out.results.length>=$num)break;
          var a=links[i];
          var img=a.querySelector('img[src^="http"], img[data-src^="http"]');
          if(!img)continue;
          var thumb=img.src||img.getAttribute('data-src')||'';
          if(!thumb||thumb.indexOf('data:')===0)continue;
          var full='';
          try{
            var q=(a.href||'').split('?')[1]||'';
            var ps=q.split('&');
            for(var k=0;k<ps.length;k++){
              var kv=ps[k].split('=');
              if(kv[0]==='imgurl'){full=decodeURIComponent(kv.slice(1).join('='));break;}
            }
          }catch(e){}
          out.results.push({title:img.alt||'',thumbnail:thumb,url:full||thumb});
        }
        if(out.results.length===0){
          var imgs=document.querySelectorAll('#islrg img[src^="http"], #search img[src^="http"], div[data-attrid] img[src^="http"]');
          for(var m=0;m<imgs.length;m++){
            if(out.results.length>=$num)break;
            var im=imgs[m];
            if(im.width<50||im.height<50)continue;
            out.results.push({title:im.alt||'',thumbnail:im.src,url:im.src});
          }
        }
        if(out.results.length===0){
          var main=document.querySelector('#islrg, #search, [role="main"], body');
          if(main)out.raw=(main.innerText||'').substring(0,600);
        }
        return JSON.stringify(out);
        """.trimIndent(),
    )

    // Lens 结果页：AI 概览文本区间 + 视觉匹配（heading 的最近链接）+ 商品（h3 + 价格正则）。
    fun lens(): String = wrap(
        """
        var out={ai_overview:'',visual_matches:[],product_results:[],raw:''};
        var bodyText=document.body?document.body.innerText:'';
        var aiIdx=bodyText.indexOf('AI Overview');
        if(aiIdx!==-1){
          var after=bodyText.substring(aiIdx+11,aiIdx+1500);
          var markers=['Visual matches','Exact matches','Products','Related links','Footer'];
          var end=after.length;
          for(var m=0;m<markers.length;m++){
            var idx=after.indexOf(markers[m]);
            if(idx!==-1&&idx<end)end=idx;
          }
          var ai=after.substring(0,end).trim();
          if(ai.charAt(0)==='\n')ai=ai.substring(1).trim();
          var dive=ai.indexOf('Dive deeper');
          if(dive!==-1)ai=ai.substring(0,dive).trim();
          out.ai_overview=ai;
        }
        var skip={'Choose what you\'re giving feedback on':1,'Customised date range':1,'Search Results':1,'Filters and topics':1};
        var heads=document.querySelectorAll('div[role="heading"]');
        for(var i=0;i<heads.length;i++){
          if(out.visual_matches.length>=8)break;
          var h=heads[i];
          var text=(h.innerText||'').trim();
          if(!text||text.length<3||skip[text])continue;
          var link=h.closest?h.closest('a[href]'):null;
          if(!link)continue;
          var href=link.href||'';
          if(href.indexOf('google.com/search')!==-1)continue;
          var lines=(link.innerText||'').trim().split('\n');
          var source=(lines.length>1&&lines[0]!==text)?lines[0]:'';
          out.visual_matches.push({name:text,url:href,source:source});
        }
        var h3s=document.querySelectorAll('h3');
        for(var j=0;j<h3s.length;j++){
          if(out.product_results.length>=5)break;
          var h3=h3s[j];
          var t=(h3.innerText||'').trim();
          if(!t||t.length<5)continue;
          var container=h3.closest?h3.closest('.g'):null;
          if(!container)continue;
          var le=container.querySelector('a[href^="http"]');
          if(!le)continue;
          var ct=container.innerText||'';
          var pm=ct.match(/(US?${'$'}|€|£|CHF|MX${'$'}|¥)\s*[\d,.]+/);
          out.product_results.push({name:t,url:le.href,price:pm?pm[0]:''});
        }
        if(!out.ai_overview&&out.visual_matches.length===0&&out.product_results.length===0){
          var main=document.querySelector('[role="main"], body');
          if(main)out.raw=(main.innerText||'').substring(0,800);
        }
        return JSON.stringify(out);
        """.trimIndent(),
    )

    // ---- Lens 本地上传辅助（GoogleLensSession 用） ----

    // 分块累积 base64（base64 字符集安全，无需转义）。
    fun lensUploadChunk(chunk: String): String =
        "try{window.__gImg=(window.__gImg||'')+'" + chunk + "'}catch(e){}"

    // DataTransfer 喂 input.files（纯 JS，无需 WebChromeClient / 系统选择器）。
    // 返回 'OK'（已派发 change，等待结果页）/'NOINPUT'（没找到文件输入，调用方可点相机按钮后重试）/'ERR:…'。
    fun lensUploadDispatch(): String =
        """
        (function(){
          try{
            var b64=window.__gImg||'';
            if(!b64)return 'ERR:NOIMG';
            var s=atob(b64);
            var arr=new Uint8Array(s.length);
            for(var i=0;i<s.length;i++)arr[i]=s.charCodeAt(i);
            var input=document.querySelector("input[type='file']");
            if(!input)return 'NOINPUT';
            var dt=new DataTransfer();
            dt.items.add(new File([arr],'image.jpg',{type:'image/jpeg'}));
            input.files=dt.files;
            input.dispatchEvent(new Event('change',{bubbles:true}));
            return 'OK';
          }catch(e){return 'ERR:'+e;}
        })()
        """.trimIndent()

    // 点相机/Lens 按钮（打开上传面板，面板里才有 input[type=file]）。
    fun lensCameraClick(): String =
        """
        (function(){
          try{
            var b=document.querySelector("[aria-label='Search by image'], .Gdd5U, .nDcEnd, .tdAaF, [aria-label*='Google Lens'], [aria-label*='camera']");
            if(b){b.click();return 1;}
            return 0;
          }catch(e){return 0;}
        })()
        """.trimIndent()

    // consent 同意页按钮点击兜底（多语精确匹配；主防线 = SOCS cookie 预植）。
    fun consentDismiss(): String =
        """
        (function(){
          var texts=['Accept all','Reject all','I agree','Alle akzeptieren','Alle ablehnen',
                     'Tout accepter','Tout refuser','Aceptar todo','Rechazar todo','Accetta tutto','Rifiuta tutto','全部接受','全部拒绝'];
          var btns=document.querySelectorAll('button, div[role="button"]');
          for(var i=0;i<btns.length;i++){
            var t=(btns[i].innerText||'').trim();
            for(var j=0;j<texts.length;j++){
              if(t===texts[j]){btns[i].click();return 1;}
            }
          }
          return 0;
        })()
        """.trimIndent()
}
