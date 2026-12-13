const find = selector => document.querySelector(selector);
const menu = find('#menu');
const nav = find('nav');
document.body.classList.add('js');
function showMenu(open) {
  menu.setAttribute('aria-expanded', String(open));
  nav.classList.toggle('open', open);
}
menu.onclick = () => showMenu(!nav.classList.contains('open'));
document.addEventListener('click', e => {
  if (!menu.contains(e.target)) showMenu(false);
});
document.addEventListener('keydown', e => {
  if (e.key === 'Escape' && nav.classList.contains('open')) {
    showMenu(false);
    menu.focus();
  }
});
const links = [...nav.querySelectorAll('a')];
const targets = links.map(link => find(link.hash));
function updateCurrent() {
  let index = 0;
  targets.forEach((section, i) => {
    if (section.getBoundingClientRect().top <= 120) index = i;
  });
  if (window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 2) index = links.length - 1;
  links.forEach((link, i) => {
    if (i === index) link.setAttribute('aria-current','location');
    else link.removeAttribute('aria-current');
  });
}
updateCurrent();
window.addEventListener('scroll',updateCurrent,{passive:true});
const modal = find('#scanner');
if (typeof modal.showModal === 'function') {
  find('#scan').onclick = event => { event.preventDefault(); modal.showModal(); };
  modal.onclick = event => {
    if (event.target !== modal) return;
    const r = modal.getBoundingClientRect();
    if (event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) modal.close();
  };
}
const copy = find('#copy');
if (navigator.clipboard) {
  copy.hidden = false;
  copy.onclick = async () => {
    try {
      await navigator.clipboard.writeText(find('#checksum').textContent);
      copy.textContent = '已复制';
    } catch {
      copy.textContent = '请手动复制';
    }
    setTimeout(() => { copy.textContent = '复制'; }, 2200);
  };
}
