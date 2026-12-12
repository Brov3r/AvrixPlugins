const updateHeader = () => {
    document.querySelector('.site-header')?.toggleAttribute('data-scrolled', window.scrollY > 0);
};

window.addEventListener('scroll', updateHeader, { passive: true });
window.addEventListener('pageshow', updateHeader);
document.addEventListener('astro:after-swap', updateHeader);
updateHeader();
