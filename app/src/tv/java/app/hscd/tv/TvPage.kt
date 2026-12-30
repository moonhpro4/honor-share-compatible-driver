package app.hscd.tv

/** The page a phone opens after scanning the code. */
object TvPage {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")

    fun html(tvName: String, code: String, offers: List<String>): String {
        val fromTv = if (offers.isEmpty()) "" else
            "<h2>From the TV</h2>" + offers.mapIndexed { i, n ->
                "<a class=row href=\"/$code/get/$i\" download>${esc(n)}<b>Download</b></a>"
            }.joinToString("")
        return """<!DOCTYPE html>
<html lang=en><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Send to ${esc(tvName)}</title>
<style>
:root{color-scheme:light dark;--card:#e9edf6;--blue:#2456d6}
@media(prefers-color-scheme:dark){:root{--card:#1e232e;--blue:#3f72f0}}
body{font:17px/1.45 system-ui,sans-serif;max-width:32rem;margin:0 auto;padding:28px 18px}
h1{font-size:1.6rem;line-height:1.2;overflow-wrap:anywhere}h2{font-size:1.1rem;margin-top:2rem}
label{display:block;background:var(--blue);color:#fff;text-align:center;padding:20px;border-radius:16px;font-weight:600;font-size:1.15rem}
label:focus-within{outline:3px solid;outline-offset:3px}
input{position:absolute;opacity:0;width:1px;height:1px}
.row{display:block;background:var(--card);border-radius:12px;padding:14px;margin-top:10px;overflow-wrap:anywhere;color:inherit;text-decoration:none}
.row b{display:block;font-weight:600;font-size:.9rem}progress{width:100%;accent-color:var(--blue)}
</style>
<h1>Send to ${esc(tvName)}</h1>
<label>Choose files<input id=f type=file multiple></label>
<p>Keep this page open until every file says Sent.</p>
<div id=list></div>
$fromTv
<script>
const list=document.getElementById('list'),queue=[];let busy=false;
document.getElementById('f').onchange=e=>{for(const f of e.target.files)add(f);e.target.value='';next()};
function add(file){
  const row=document.createElement('div'),name=document.createElement('span'),state=document.createElement('b');
  row.className='row';name.textContent=file.name;state.textContent='Waiting';row.append(name,state);
  list.append(row);queue.push({file,row,state});
}
function next(){
  if(busy||!queue.length)return;busy=true;
  const {file,row,state}=queue.shift(),bar=document.createElement('progress'),x=new XMLHttpRequest();
  bar.max=100;bar.value=0;row.append(bar);state.textContent='Sending';
  x.upload.onprogress=e=>{if(e.lengthComputable){const p=Math.floor(100*e.loaded/e.total);bar.value=p;state.textContent='Sending '+p+'%'}};
  x.onloadend=()=>{
    bar.remove();busy=false;
    if(x.status==200)state.textContent='Sent ✓';
    else{state.textContent='Not sent. Tap to try again';row.onclick=()=>{row.onclick=null;state.textContent='Waiting';queue.push({file,row,state});next()}}
    next();
  };
  x.open('PUT','/$code/send?name='+encodeURIComponent(file.name));x.send(file);
}
</script>
</html>"""
    }
}
