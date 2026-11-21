package com.mine.minechat.core.tools.local.webgrab

// 抓取格式：markdown（默认，正文清洗）/ html（整页源码）/ text（纯文本）三档对外；
// Custom = 内部结构化抽取档（谷歌工具组用，不经 parse 对外解析）——produceJs 自带
// __dshBuf 赋值与长度尾巴，产出 JSON 单串，走同一条分块读回链路。
internal sealed interface GrabFormat {
    val wire: String

    data object MARKDOWN : GrabFormat {
        override val wire = "markdown"
    }

    data object HTML : GrabFormat {
        override val wire = "html"
    }

    data object TEXT : GrabFormat {
        override val wire = "text"
    }

    data class Custom(val produceJs: String) : GrabFormat {
        override val wire = "custom"
    }

    companion object {
        // 宽松解析：接受 md/markdown/HTML/text/纯文本等写法，未知值回 null（调用方报可读错误）。
        fun parse(raw: String?): GrabFormat? = when (raw?.trim()?.lowercase()) {
            null, "" -> MARKDOWN
            "md", "markdown", "mkd" -> MARKDOWN
            "html", "htm", "source", "源码" -> HTML
            "text", "txt", "plain", "纯文本" -> TEXT
            else -> null
        }
    }
}

// 注入页面的抓取脚本（JS 源码拼装）：三段脚本与 GrabFormat 一一对应，全部同步求值（detached WebView 可跑）。
// 结果塞进 window.__dshBuf，由宿主分块 substr 读回。
internal object WebGrabScript {

    // 结果暂存变量名（宿主读回时也用这个）。
    const val BUF = "window.__dshBuf"

    // 求值返回「字符数」的尾巴（宿主先问长度再分块读）。
    const val LEN_TAIL = ";($BUF||'').length"

    // 正文容器 + 噪声清洗（Markdown/纯文本共用）：选 article/main/[role=main]，伪容器退回 body，删噪声标签/区块。
    private const val PICK_ROOT_JS = """
        var __root=(function(){
          var bodyLen=(document.body?document.body.textContent||'':'').length;
          var root=null;
          var cands=document.querySelectorAll('article,main,[role=main]');
          for(var i=0;i<cands.length;i++){
            if((cands[i].textContent||'').length>=bodyLen*0.25){root=cands[i];break;}
          }
          if(!root)root=document.body;
          if(!root)return null;
          var kill=function(el){if(el&&el.parentNode){el.parentNode.removeChild(el);}};
          var tags=root.querySelectorAll('script,style,noscript,template,iframe,frame,frameset,object,embed,svg,canvas,form,button,select,textarea,input,label,video,audio,map,nav,aside,footer,header,dialog');
          for(var j=0;j<tags.length;j++){
            var el=tags[j];
            if(el===root)continue;
            if(el.nodeName==='HEADER'&&el.querySelector('h1,h2,h3'))continue;
            kill(el);
          }
          var words={comment:1,comments:1,recommend:1,recommended:1,related:1,advert:1,ad:1,ads:1,adv:1,banner:1,sidebar:1,toolbar:1,popup:1,modal:1,dialog:1,breadcrumb:1,crumb:1,pagination:1,pager:1,subscribe:1,copyright:1,beian:1,qrcode:1,social:1,share:1,shares:1,download:1,login:1,register:1,signup:1,search:1,menu:1,nav:1,navbar:1,navigation:1,topbar:1,footer:1,dropdown:1,carousel:1,slider:1,rating:1,vote:1,donate:1,tips:1,toast:1,loading:1,mask:1,layer:1};
          var toks=function(el){
            var c=el.className;
            var s=(c&&typeof c!=='string'?c.baseVal:c)+' '+(el.id||'')+' '+(el.getAttribute('role')||'');
            return s.toLowerCase().split(/[^a-z0-9]+/);
          };
          var isNoise=function(el){
            var t=toks(el);
            for(var k=0;k<t.length;k++){if(t[k]&&words[t[k]])return true;}
            return false;
          };
          var blocks=root.querySelectorAll('[class],[id],[role]');
          var rootText=root.textContent||'';
          for(var m=0;m<blocks.length;m++){
            var b=blocks[m];
            if(b===root)continue;
            if(b.nodeName==='ARTICLE'||b.nodeName==='MAIN'||b.nodeName==='H1'||b.nodeName==='H2'||b.nodeName==='H3')continue;
            if((b.textContent||'').length>rootText.length*0.5)continue;
            if(isNoise(b))kill(b);
          }
          return root;
        })();
    """

    // HTML 格式：原样返回整页源码，不做任何清洗（给模型自己解析用）。
    fun html(): String = "try{$BUF=document.documentElement?document.documentElement.outerHTML:'';}" +
        "catch(e){$BUF='';}$LEN_TAIL"

    // 纯文本格式：清洗后的正文容器取 innerText（保留块级换行，去掉标签）。
    fun text(): String = "try{$PICK_ROOT_JS" +
        "$BUF=(__root&&(__root.innerText||__root.textContent))||'';}catch(e){$BUF='';}$LEN_TAIL"

    // Markdown 格式：turndown.js + 正文清洗 + Turndown 转换（链接扁平化；行级清理在 WebGrabFilter.tidyMarkdown）。
    fun markdown(turndownJs: String): String {
        require(turndownJs.isNotBlank()) { "turndown.js 为空" }
        return turndownJs + ";try{" + PICK_ROOT_JS +
            "var __td=new TurndownService({headingStyle:'atx',codeBlockStyle:'fenced',bulletListMarker:'-',br:''});" +
            // 链接扁平化：a 内块级子元素的换行/空白折叠为单空格
            "__td.addRule('flatLink',{" +
            "filter:function(node){return node.nodeName==='A'&&node.getAttribute('href');}," +
            "replacement:function(content,node){" +
            "var href=node.getAttribute('href').replace(/([()])/g,'\\\\\$1');" +
            "var text=content.replace(/\\s*\\n+\\s*/g,' ').replace(/\\s+/g,' ').trim();" +
            "return text?'['+text+']('+href+')':'';" +
            "}});" +
            "$BUF=(__root&&__td.turndown(__root))||'';" +
            "}catch(e){$BUF='';}$LEN_TAIL"
    }

    // 分块读取脚本：window.__dshBuf.substr(offset,n)。
    fun chunk(offset: Int, count: Int): String = "($BUF||'').substr($offset,$count)"

    // 读完即释放渲染进程里的大字符串。
    fun release(): String = "try{$BUF=null;}catch(e){}"

    // 伪造可见性：detached WebView 的 visibilityState 可能是 hidden，部分站点会因此不跑懒加载。
    fun forceVisible(): String = "try{" +
        "Object.defineProperty(document,'visibilityState',{get:function(){return 'visible';},configurable:true});" +
        "Object.defineProperty(document,'hidden',{get:function(){return false;},configurable:true});" +
        "document.dispatchEvent(new Event('visibilitychange'));" +
        "}catch(e){}"
}
