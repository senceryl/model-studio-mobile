const term = new Terminal({cursorBlink:true, fontSize:14, scrollback:5000,
  theme:{background:'#101419',foreground:'#ecf3f8',cursor:'#77e4bc'}});
const fit = new FitAddon.FitAddon();
term.loadAddon(fit);
const root = document.getElementById('tty');
term.open(root);
term.onData(data => Studio.input(data));
term.onResize(({rows,cols}) => Studio.resize(rows,cols));
new ResizeObserver(() => { if(root.clientWidth && root.clientHeight) fit.fit(); }).observe(root);
root.addEventListener('click',()=>term.focus());
window.feed = data => term.write(Uint8Array.from(atob(data),c=>c.charCodeAt(0)));
fit.fit();
Studio.ready(term.rows,term.cols);
