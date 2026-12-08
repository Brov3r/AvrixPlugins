/**
 * Floating "back to top" button shared by all pages.
 */

import * as i18n from './i18n.js';

const button = document.createElement('button');
button.className = 'back-to-top';
button.type = 'button';
button.dataset.backToTop = '';
button.innerHTML = '<iconify-icon icon="lucide:arrow-up" class="icon" aria-hidden="true"></iconify-icon>';
document.body.append(button);

const updateLabel = () => {
    button.setAttribute('aria-label', i18n.t('backToTop'));
};

const updateVisibility = () => {
    button.classList.toggle('is-visible', window.scrollY > 600);
};

button.addEventListener('click', () => {
    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    window.scrollTo({ top: 0, behavior: reduced ? 'auto' : 'smooth' });
});

window.addEventListener('scroll', updateVisibility, { passive: true });
i18n.onChange(updateLabel);
updateLabel();
updateVisibility();
