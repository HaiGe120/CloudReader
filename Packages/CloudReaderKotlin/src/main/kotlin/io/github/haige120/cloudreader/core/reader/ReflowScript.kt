package io.github.haige120.cloudreader.core.reader

/** Script used only after preparing script-free local HTML. The bridge belongs to the host. */
object ReflowScript {
    val script = """
(function(){
 ${PassageScript.install}
 const map=window.cloudPassage;
 // Android WebView can report the zoomed-out overflow width as innerWidth. Use
 // the CSS layout viewport that actually sizes 100vw columns and 100vh pages.
 const viewWidth=()=>Math.min(innerWidth,document.documentElement.clientWidth||innerWidth);
 const viewHeight=()=>Math.min(innerHeight,document.documentElement.clientHeight||innerHeight);
 let moved=false, relativeY=0, pageCount=1, spacer=null;
 let mode='PAGE',gap=28,stride=viewWidth()+28, columns=1, configured=false, lastConfig,pendingRestore=null,configEpoch=0,restoreEpoch=0;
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
 const extent=()=>Math.max(0,mode==='SCROLL'?scrollElement().scrollHeight-viewHeight():scrollElement().scrollWidth-viewWidth());
 const progress=()=>extent()===0?0:(mode==='SCROLL'?scrollY:scrollX)/extent();
 const textAnchor=()=>{
    const point=map.capture();relativeY=point?point.y:0;return point?point.offset:0;
 };
 // A resize callback arrives after the browser has already rewrapped the text.
 // Keep the passage that was reported before that resize until the reader moves.
 let passage=null, restoredY=null, changingLayout=false;
 // Switching from columns to scrolling first resets the old horizontal offset.
 // WebKit can deliver that scroll before the new passage is restored.
 const userInput=()=>{changingLayout=false;};
 for(const event of ['wheel','mousedown','touchmove','keydown'])
    addEventListener(event,userInput,{capture:true,passive:true});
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
 const horizontal=x=>scrollTo(Math.min(extent(),Math.max(0,Math.floor(x/stride)*stride)),0);
 const restoreAnchor=(offset,y=0,length=0)=>{
    passage=offset;relativeY=y;
    const r=map.range(offset,length);
    if(length>0)map.mark(r);
    if(!length && !offset){scrollTo(0,0);restoredY=mode==='SCROLL'?0:null;}
    else if(r){
        const rect=r.getClientRects()[0]||r.getBoundingClientRect();
        if(mode==='SCROLL'){scrollTo(0,scrollY+rect.top-y*viewHeight());restoredY=scrollY;}
        else horizontal(scrollX+rect.left);
    }
    map.refresh();report();
 };
 const measure=()=>{
    if(spacer)spacer.remove();spacer=null;
    if(mode==='SCROLL')return;
    const css=getComputedStyle(document.body);
    const actualGap=parseFloat(css.columnGap);
    stride=viewWidth()+(Number.isFinite(actualGap)?actualGap:gap);
    const width=document.body.scrollWidth;
    pageCount=Math.max(1,Math.ceil((width+gap-1)/(stride/columns)));
    if(columns===2){
        const content=document.createRange();content.selectNodeContents(document.body);
        const right=content.getBoundingClientRect().right+scrollX;
        if(right>0 && right<stride/2)pageCount=1;
        // Supply the empty half of an odd final spread without inserting text or another page.
        if(pageCount>1 && pageCount%2){
            spacer=document.createElementNS('http://www.w3.org/1999/xhtml','div');
            spacer.style.cssText='position:absolute;top:0;width:1px;height:1px;pointer-events:none;left:'+
                (Math.floor(pageCount/columns)*stride+viewWidth()-1)+'px';
            document.documentElement.appendChild(spacer);
        }
    }
 };
 let timer;
 const report=()=>{clearTimeout(timer);timer=setTimeout(()=>{
    if(pendingRestore||viewWidth()<=0||viewHeight()<=0)return;
    const pages=mode==='SCROLL'?Math.max(1,Math.ceil(scrollElement().scrollHeight/viewHeight())):pageCount;
    const physical=mode==='SCROLL'?Math.floor(scrollY/viewHeight())+1:Math.round(scrollX/stride)*columns+1;
    nativeReader.location(Math.max(0,Math.min(1,progress())),Math.min(physical,pages),pages,currentPassage(),relativeY,moved);
    moved=false;changingLayout=false;
 },150);};
 const showFragment=id=>{
    moved=true;
    const element=document.getElementById(id)||document.getElementsByName(id)[0];
    if(!element) scrollTo(0,0);
    else {
        const box=element.getBoundingClientRect();
        if(mode==='SCROLL')scrollTo(0,scrollY+box.top);
        else scrollTo(Math.floor((scrollX+box.left)/stride)*stride,0);
    }
    report();
 };
 const applyPending=()=>{if(!pendingRestore||!configured||viewWidth()<=0||viewHeight()<=0)return;document.body.getBoundingClientRect();const target=pendingRestore;pendingRestore=null;passage=null;restoredY=null;if(target.fragment!==undefined)showFragment(target.fragment);else if(target.anchor!==undefined)restoreAnchor(target.anchor,target.y,target.length);else{if(mode==='SCROLL'){scrollTo(0,target.fraction*extent());restoredY=scrollY;}else scrollTo(Math.min(extent(),Math.round(target.fraction*extent()/stride)*stride),0);report();}};
 window.reader={
 restoreFragment(fragment){restoreEpoch++;pendingRestore={fragment};requestAnimationFrame(applyPending);},
 nearby(){return map.context().nearby;},
 restoreSource(offset,y=0,length=0){
    restoreEpoch++;pendingRestore={anchor:!length && beginsChapter(offset)?0:Math.max(0,offset),y,length};
    requestAnimationFrame(applyPending);
 },
 clearMatch(){map.clear();},
 configure(size,font,bg,fg,layout){changingLayout=true;const epoch=++configEpoch,restoration=restoreEpoch,target=pendingRestore;const hadConfig=configured;const anchor=hadConfig?currentPassage():0,keepY=relativeY;configured=true;lastConfig=[size,font,bg,fg,layout];mode=layout;columns=layout==='SPREAD'&&viewWidth()>=700?2:1;stride=viewWidth()+gap;
 const margin=Math.max(22,Math.min(42,viewWidth()*.045));
 let style=document.getElementById('reader-style');if(!style){style=document.createElementNS('http://www.w3.org/1999/xhtml','style');style.id='reader-style';document.head.appendChild(style);}
 style.textContent=typography+'html,body{margin:0;background:'+bg+';color:'+fg+';font:'+size+'px/1.5 '+font+';overflow-wrap:anywhere;}'+
   (layout==='SCROLL'?'body{padding:0 '+margin+'px;max-width:780px;margin:auto;}':
   'html{overflow:hidden;}body{width:100vw;height:100vh;column-width:'+((viewWidth()-gap*(columns-1))/columns)+'px;column-gap:'+gap+'px;column-fill:auto;}body>:not(img){padding-inline:'+margin+'px;}');
 requestAnimationFrame(()=>{if(epoch!==configEpoch)return;measure();if(pendingRestore)applyPending();else if(restoration!==restoreEpoch)return;else if(target){pendingRestore=target;applyPending();}else if(hadConfig)restoreAnchor(anchor,keepY);else report();});},
 restore(fraction){restoreEpoch++;pendingRestore={fraction:Math.max(0,Math.min(1,fraction))};requestAnimationFrame(applyPending);},
 turn(direction){const current=mode==='SCROLL'?scrollY:scrollX;const amount=mode==='SCROLL'?viewHeight()*.85:stride;const target=Math.max(0,Math.min(extent(),current+direction*amount));if(Math.abs(target-current)<2){nativeReader.boundary(direction);return;}moved=true;passage=null;restoredY=null;if(mode==='SCROLL')scrollTo(0,target);else scrollTo(target,0);report();}
 };
 addEventListener('scroll',()=>{
    if(mode==='SCROLL' && scrollY!==restoredY && !changingLayout && !pendingRestore){passage=null;restoredY=null;moved=true;}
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
