package io.github.haige120.cloudreader.core.reader

/** The rendered side of BookSearchIndex.bodyText. Only numeric locations cross the reader bridge. */
object PassageScript {
    val install = """
    (function(){
      if (window.cloudPassage) return;
      const root=document.body || document.documentElement;
      const viewWidth=()=>Math.min(innerWidth,document.documentElement.clientWidth||innerWidth);
      const viewHeight=()=>Math.min(innerHeight,document.documentElement.clientHeight||innerHeight);
      const rows=[], starts=new WeakMap();
      let size=0, previous=null;
      const walker=document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
      while(walker.nextNode()){
        const node=walker.currentNode, parent=node.parentElement;
        if(!parent || parent.closest('script,style,title,head,noscript,template,rt,svg,textarea,[hidden],[aria-hidden="true"]'))continue;
        const block=parent.closest('${BookSearchIndex.BLOCKS}');
        if(!node.length || (!node.data.trim() && (!size || !block || block!==previous)))continue;
        if(size && (block!==previous || (node.previousSibling && node.previousSibling.nodeName.toLowerCase()==='br')))size++;
        rows.push({node,start:size}); starts.set(node,size);
        size+=node.length;previous=block;
      }
      function rowAt(index){
        let lo=0, hi=rows.length;
        while(lo+1<hi){const mid=(lo+hi)>>>1;if(rows[mid].start<=index)lo=mid;else hi=mid;}
        return rows[lo];
      }
      function range(offset,length){
        if(!rows.length || !Number.isInteger(offset) || offset<0 || offset>=size)return null;
        const end=Math.min(size,offset+Math.max(1,length||0)),a=rowAt(offset),b=rowAt(end-1);
        if(offset>=a.start+a.node.length)return null;
        const r=document.createRange();
        r.setStart(a.node,offset-a.start);r.setEnd(b.node,Math.min(b.node.length,end-b.start));return r;
      }
      function point(node,index){
        if(!starts.has(node) || !node.length)return null;
        const offset=starts.get(node)+Math.max(0,Math.min(node.length-1,index));
        const rect=range(offset,1).getClientRects()[0];
        if(!rect||rect.right<=0||rect.left>=viewWidth()||rect.bottom<=0||rect.top>=viewHeight())return null;
        return {offset,y:Math.max(0,Math.min(.85,rect.top/viewHeight()))};
      }
      function capture(){
        if(viewWidth()<2 || viewHeight()<2)return null;
        for(const y of [12,30,54,96,viewHeight()/3,viewHeight()/2]){
          for(const x of [48,viewWidth()/4,viewWidth()/2]){
            const hit=document.caretRangeFromPoint && document.caretRangeFromPoint(x,y);
            const p=hit && point(hit.startContainer,hit.startOffset); if(p)return p;
          }
        }
        for(const row of rows){
          const r=document.createRange();r.selectNodeContents(row.node);
          const rect=r.getBoundingClientRect();
          if(rect.bottom<=0||rect.top>=viewHeight()||rect.right<=0||rect.left>=viewWidth())continue;
          let lo=0,hi=row.node.length;
          while(lo<hi){
            const m=(lo+hi)>>>1, box=range(row.start+m,1).getBoundingClientRect();
            if(box.right<=0||box.bottom<=0)lo=m+1;else hi=m;
          }
          const p=point(row.node,lo);if(p)return p;
        }
        return null;
      }
      // Context stays in the open reader until the user chooses Ask AI.
      function context(){
        const root=document.scrollingElement||document.documentElement;
        const vertical=root.scrollHeight-viewHeight(),horizontal=root.scrollWidth-viewWidth();
        const atStart=Math.abs(scrollX)<2 && scrollY<2;
        const atEnd=horizontal-Math.abs(scrollX)<3 && vertical-scrollY<3;
        const anchor=atStart?0:(capture()?.offset||0);
        const start=Math.max(0,anchor-3000),end=anchor+6000;
        let excerpt='',previousEnd=start;
        for(const row of rows){
          if(row.start>=end)break;
          if(row.start+row.node.length<=start)continue;
          if(row.start>previousEnd)excerpt+='\n';
          excerpt+=row.node.data.slice(Math.max(0,start-row.start),end-row.start);
          previousEnd=row.start+row.node.length;
        }
        return {nearby:excerpt.trim(),atStart,atEnd};
      }
      let marked=null,boxes=[];
      function clear(){
        marked=null;
        if(window.CSS && CSS.highlights)CSS.highlights.delete('cloudreader-match');
        boxes.forEach(el=>el.remove());boxes=[];
      }
      function mark(r){
        clear(); if(!r)return;
        marked=r;
        if(window.CSS && CSS.highlights && typeof Highlight!=='undefined'){
          if(!document.getElementById('cloud-match-style')){
            const style=document.createElementNS('http://www.w3.org/1999/xhtml','style');
            style.id='cloud-match-style';
            style.textContent='::highlight(cloudreader-match){background-color:#ffdb65;color:#171509}';
            (document.head||root).appendChild(style);
          }
          CSS.highlights.set('cloudreader-match',new Highlight(r));
        }else{
          // Highlights in older WebKit must not change text-node offsets or column flow.
          Array.from(r.getClientRects()).slice(0,100).forEach(rect=>{
            const box=document.createElementNS('http://www.w3.org/1999/xhtml','div');
            box.setAttribute('data-cloudreader-highlight','');
            box.setAttribute('aria-hidden','true');
            // Readium themes force transparent backgrounds and can offset the containing block.
            const x=rect.left+scrollX,y=rect.top+scrollY;
            box.style.cssText='pointer-events:none!important;position:absolute!important;z-index:10000!important;'+
              'margin:0!important;padding:0!important;border:0!important;background-color:rgba(255,190,30,.48)!important;'+
              'left:'+x+'px;top:'+y+'px;width:'+rect.width+'px;height:'+rect.height+'px';
            document.documentElement.appendChild(box);boxes.push(box);
            const actual=box.getBoundingClientRect();
            box.style.left=(x+rect.left-actual.left)+'px';
            box.style.top=(y+rect.top-actual.top)+'px';
          });
        }
      }
      // The overlay fallback must follow font loads and delayed pagination, just like a native range.
      let frame=0;
      function realign(){
        if(!boxes.length || frame)return;
        frame=requestAnimationFrame(()=>{
          frame=0;
          if(!boxes.length || !marked)return;
          const rect=marked.getClientRects()[0],box=boxes[0].getBoundingClientRect();
          if(!rect || ['left','top','width','height'].some(k=>Math.abs(rect[k]-box[k])>.75))mark(marked);
        });
      }
      if(!window.CSS || !CSS.highlights || typeof Highlight==='undefined'){
        if(window.ResizeObserver)new ResizeObserver(realign).observe(root);
        document.fonts?.addEventListener?.('loadingdone',realign);
        window.addEventListener('resize',realign);
        window.addEventListener('scroll',realign,{passive:true});
      }
      window.cloudPassage={range,capture,context,mark,clear,size,refresh(){if(marked)mark(marked);}};
    })();
    """.trimIndent()
}
