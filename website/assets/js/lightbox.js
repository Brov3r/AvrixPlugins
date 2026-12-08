/**
 * Screenshot lightbox with keyboard navigation.
 */

/**
 * Wires the lightbox overlay to every [data-lightbox] trigger on the page.
 */
export function initLightbox() {
    const root = document.getElementById('lightbox');
    const image = document.getElementById('lightbox-image');
    const counter = document.getElementById('lightbox-counter');

    if (!root || !image) return;

    const prev = root.querySelector('[data-lightbox-prev]');
    const next = root.querySelector('[data-lightbox-next]');
    const closeButton = root.querySelector('.lightbox__close');

    let triggers = [];
    let index = 0;
    let lastFocus = null;

    const update = () => {
        const trigger = triggers[index];
        if (!trigger) return;

        image.src = trigger.dataset.lightbox;
        image.alt = trigger.dataset.lightboxAlt || '';
        counter.textContent = triggers.length > 1 ? `${index + 1} / ${triggers.length}` : '';
        prev.hidden = triggers.length < 2;
        next.hidden = triggers.length < 2;
    };

    const open = (trigger) => {
        triggers = Array.from(document.querySelectorAll('[data-lightbox]'));
        index = triggers.indexOf(trigger);
        if (index < 0) return;

        lastFocus = trigger;
        root.hidden = false;
        root.setAttribute('aria-hidden', 'false');
        document.body.classList.add('lightbox-open');
        update();
        closeButton?.focus();
    };

    const close = () => {
        root.hidden = true;
        root.setAttribute('aria-hidden', 'true');
        document.body.classList.remove('lightbox-open');
        image.removeAttribute('src');
        image.alt = '';
        lastFocus?.focus();
    };

    const step = (delta) => {
        if (triggers.length < 2) return;
        index = (index + delta + triggers.length) % triggers.length;
        update();
    };

    document.addEventListener('click', (event) => {
        const trigger = event.target.closest?.('[data-lightbox]');
        if (trigger) {
            event.preventDefault();
            open(trigger);
            return;
        }

        if (event.target.closest?.('[data-lightbox-close]')) {
            close();
        } else if (event.target.closest?.('[data-lightbox-prev]')) {
            step(-1);
        } else if (event.target.closest?.('[data-lightbox-next]')) {
            step(1);
        }
    });

    document.addEventListener('keydown', (event) => {
        if (root.hidden) return;

        if (event.key === 'Escape') {
            event.preventDefault();
            close();
        } else if (event.key === 'ArrowLeft') {
            event.preventDefault();
            step(-1);
        } else if (event.key === 'ArrowRight') {
            event.preventDefault();
            step(1);
        }
    });
}
