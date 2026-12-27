package io.github.haige120.cloudreader.core.reader

/** Script used only after preparing script-free local HTML. The bridge belongs to the host. */
object ReflowScript {
    val script = """
(function(){
 let mode='PAGE',gap=28,stride=innerWidth+28, columns=1, configured=false, lastConfig,pendingRestore=null,configEpoch=0,restoreEpoch=0;
 const typography=`${EpubFormatting.typography}
    body * { max-width:100%; box-sizing:border-box; }
    img { max-width:100%; max-height:90vh; object-fit:contain; }
    a { color:inherit; }
    [data-reader-align="center"] { text-align:center; }
    [data-reader-align="right"] { text-align:right; }
    [data-reader-align="left"] { text-align:left; }
    [data-reader-align="end"] { text-align:end; }
    body[data-cloudreader-cover] { padding:0!important; max-width:none!important; }
    body[data-cloudreader-cover] :is(div,p,span,figure) { display:contents!important; }
    body[data-cloudreader-cover] img { display:block; width:100%; height:100vh; max-height:100vh; }
 `;
 const scrollElement=()=>document.scrollingElement||document.documentElement;
 const extent=()=>Math.max(0,mode==='SCROLL'?scrollElement().scrollHeight-innerHeight:scrollElement().scrollWidth-innerWidth);
 const progress=()=>extent()===0?0:(mode==='SCROLL'?scrollY:scrollX)/extent();
 const textAnchor=()=>{let offset=0;const walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);let node;while(node=walker.nextNode()){const range=document.createRange();range.selectNodeContents(node);const rects=Array.from(range.getClientRects());if(rects.some(r=>r.right>0&&r.left<innerWidth&&r.bottom>0&&r.top<innerHeight)){let lo=0,hi=node.length;while(lo<hi){const mid=(lo+hi)>>1;range.setStart(node,mid);range.setEnd(node,Math.min(node.length,mid+1));const r=range.getBoundingClientRect();if(mode==='SCROLL'?r.bottom<=0:r.right<=0)lo=mid+1;else hi=mid;}return offset+lo;}offset+=node.length;}return 0;};
 // A resize callback arrives after the browser has already rewrapped the text.
 // Keep the passage that was reported before that resize until the reader moves.
 let passage=null, restoredY=null;
 const currentPassage=()=>{
    if(passage===null)passage=(mode==='SCROLL'?scrollY:scrollX)===0?0:textAnchor();
    return passage;
 };
 // Older locations may point just past pretty-printed markup. A leading run of
 // whitespace is still the chapter start, unless it contains visible artwork.
 const beginsChapter=offset=>{
    if(offset===0)return true;
    const walker=document.createTreeWalker(document.body,NodeFilter.SHOW_ELEMENT|NodeFilter.SHOW_TEXT);
    let node;
    while(node=walker.nextNode()){
        if(node.nodeType===Node.ELEMENT_NODE){
            if(node.matches('img,svg,video,canvas,hr,br'))return false;
        }else{
            if(node.data.slice(0,offset).trim())return false;
            offset-=node.length;
            if(offset<=0)return true;
        }
    }
    return false;
 };
 const restoreAnchor=offset=>{passage=offset;
    // A zero anchor includes the chapter heading, cover, or generated title above the first text node.
    if(beginsChapter(offset)){passage=0;scrollTo(0,0);restoredY=mode==='SCROLL'?0:null;report();return;}
    const walker=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT);let node;while(node=walker.nextNode()){if(offset<node.length){const range=document.createRange();range.setStart(node,offset);range.setEnd(node,Math.min(node.length,offset+1));const rect=range.getBoundingClientRect();if(mode==='SCROLL'){scrollTo(0,scrollY+rect.top);restoredY=scrollY;}else scrollTo(Math.floor((scrollX+rect.left)/stride)*stride,0);report();return;}offset-=node.length;}report();};
 let timer;
 const report=()=>{clearTimeout(timer);timer=setTimeout(()=>{if(pendingRestore||innerWidth<=0||innerHeight<=0)return;const pages=mode==='SCROLL'?Math.max(1,Math.ceil(scrollElement().scrollHeight/innerHeight)):Math.max(1,Math.ceil((scrollElement().scrollWidth+gap)/stride));const physical=mode==='SCROLL'?Math.floor(scrollY/innerHeight)+1:Math.round(scrollX/stride)*columns+1;nativeReader.location(Math.max(0,Math.min(1,progress())),physical,mode==='SCROLL'?pages:pages*columns,currentPassage());},150);};
 const showFragment=id=>{
    const element=document.getElementById(id)||document.getElementsByName(id)[0];
    if(!element) scrollTo(0,0);
    else {
        const box=element.getBoundingClientRect();
        if(mode==='SCROLL')scrollTo(0,scrollY+box.top);
        else scrollTo(Math.floor((scrollX+box.left)/stride)*stride,0);
    }
    report();
 };
 const applyPending=()=>{if(!pendingRestore||!configured||innerWidth<=0||innerHeight<=0)return;document.body.getBoundingClientRect();const target=pendingRestore;pendingRestore=null;passage=null;restoredY=null;if(target.fragment!==undefined)showFragment(target.fragment);else if(target.anchor!==undefined)restoreAnchor(target.anchor);else{if(mode==='SCROLL')scrollTo(0,target.fraction*extent());else scrollTo(Math.min(extent(),Math.round(target.fraction*extent()/stride)*stride),0);report();}};
 window.reader={
 restoreFragment(fragment){restoreEpoch++;pendingRestore={fragment};requestAnimationFrame(applyPending);},
 nearby(){
    const anchor=textAnchor();
    const text=document.body.textContent;
    return text.slice(Math.max(0,anchor-3000),anchor+6000).trim();
 },
 restoreSource(offset){restoreEpoch++;pendingRestore={anchor:Math.max(0,offset)};requestAnimationFrame(applyPending);},
 configure(size,font,bg,fg,layout){const epoch=++configEpoch,restoration=restoreEpoch,target=pendingRestore;const hadConfig=configured;const anchor=hadConfig?currentPassage():0;configured=true;lastConfig=[size,font,bg,fg,layout];mode=layout;columns=layout==='SPREAD'&&innerWidth>=700?2:1;stride=innerWidth+gap;
 const margin=Math.max(22,Math.min(42,innerWidth*.045));
 let style=document.getElementById('reader-style');if(!style){style=document.createElementNS('http://www.w3.org/1999/xhtml','style');style.id='reader-style';document.head.appendChild(style);}
 style.textContent=typography+'html,body{margin:0;background:'+bg+';color:'+fg+';font:'+size+'px/1.5 '+font+';overflow-wrap:anywhere;}'+
   (layout==='SCROLL'?'body{padding:0 '+margin+'px;max-width:780px;margin:auto;}':
   'html{overflow:hidden;}body{width:100vw;height:100vh;column-width:'+((innerWidth-gap*(columns-1))/columns)+'px;column-gap:'+gap+'px;column-fill:auto;}body>:not(img){padding-inline:'+margin+'px;}');
 requestAnimationFrame(()=>{if(epoch!==configEpoch)return;if(pendingRestore)applyPending();else if(restoration!==restoreEpoch)return;else if(target){pendingRestore=target;applyPending();}else if(hadConfig)restoreAnchor(anchor);else report();});},
 restore(fraction){restoreEpoch++;pendingRestore={fraction:Math.max(0,Math.min(1,fraction))};requestAnimationFrame(applyPending);},
 turn(direction){const current=mode==='SCROLL'?scrollY:scrollX;const amount=mode==='SCROLL'?innerHeight*.85:stride;const target=Math.max(0,Math.min(extent(),current+direction*amount));if(Math.abs(target-current)<2){nativeReader.boundary(direction);return;}passage=null;restoredY=null;if(mode==='SCROLL')scrollTo(0,target);else scrollTo(target,0);report();}
 };
 addEventListener('scroll',()=>{
    if(mode==='SCROLL' && scrollY!==restoredY){passage=null;restoredY=null;}
    report();
 },{passive:true});
 addEventListener('resize',()=>{if(lastConfig)reader.configure(...lastConfig);});
 let wheel=0;addEventListener('wheel',event=>{if(mode==='SCROLL')return;event.preventDefault();wheel+=Math.abs(event.deltaX)>Math.abs(event.deltaY)?event.deltaX:event.deltaY;clearTimeout(window.turnTimer);window.turnTimer=setTimeout(()=>{if(Math.abs(wheel)>5)reader.turn(wheel>0?1:-1);wheel=0;},100);},{passive:false});
 addEventListener('keydown',event=>{if(event.key==='ArrowRight'||event.key==='PageDown'){event.preventDefault();reader.turn(1);}if(event.key==='ArrowLeft'||event.key==='PageUp'){event.preventDefault();reader.turn(-1);}});
 let touch;document.addEventListener('touchstart',e=>{if(e.touches.length===1)touch={x:e.touches[0].clientX,y:e.touches[0].clientY};},{passive:true});document.addEventListener('touchend',e=>{if(!touch||!e.changedTouches.length)return;const dx=e.changedTouches[0].clientX-touch.x,dy=e.changedTouches[0].clientY-touch.y;touch=null;if(mode!=='SCROLL'&&Math.abs(dx)>60&&Math.abs(dx)>Math.abs(dy)*1.5&&!String(getSelection()).trim())reader.turn(dx<0?1:-1);},{passive:true});
 document.addEventListener('click',event=>{
    if(String(getSelection()).trim())return;
    const link=event.target.closest('a[href]');
    if(!link){nativeReader.tap();return;}
    const target=new URL(link.href,location.href);
    if(target.pathname===location.pathname){
        event.preventDefault();
        let fragment=target.hash.slice(1);
        try{fragment=decodeURIComponent(fragment);}catch(_){}
        reader.restoreFragment(fragment);
    }else if(typeof nativeReader.chapterLink==='function'){
        event.preventDefault();
        nativeReader.chapterLink(target.href);
    }
 });
 report();
})();
""".trimIndent()
}
