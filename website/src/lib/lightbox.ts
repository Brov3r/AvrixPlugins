const EMPTY_IMAGE = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==';

let activeController: AbortController | null = null;

/**
 * Binds the screenshot lightbox to the current document.
 *
 * The lightbox markup is replaced on every client-side navigation, so the
 * setup is repeated after each `astro:page-load` and the listeners of the
 * previous document are torn down first.
 */
export function initLightbox(): void {
    activeController?.abort();
    activeController = null;

    const root = document.getElementById('lightbox');
    const image = root?.querySelector<HTMLImageElement>('[data-lightbox-image]');
    const video = root?.querySelector<HTMLVideoElement>('[data-lightbox-video]');
    const counter = root?.querySelector<HTMLElement>('[data-lightbox-counter]');
    if (!root || !image) return;

    const controller = new AbortController();
    const { signal } = controller;
    activeController = controller;

    const closeButton = root.querySelector<HTMLButtonElement>('.lightbox__close');
    const previous = root.querySelector<HTMLButtonElement>('[data-lightbox-prev]');
    const next = root.querySelector<HTMLButtonElement>('[data-lightbox-next]');
    const divider = root.querySelector<HTMLElement>('.lightbox__divider');
    let triggers: HTMLElement[] = [];
    let index = 0;
    let lastFocus: HTMLElement | null = null;
    let touchStartX = 0;
    let touchStartY = 0;
    let touchDeltaX = 0;
    let trackingSwipe = false;
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;

    const background = () => Array.from(document.body.children)
        .filter((element) => element !== root && element.tagName !== 'SCRIPT');

    const setBackgroundInert = (inert: boolean) => {
        for (const element of background()) {
            (element as HTMLElement).inert = inert;
        }
    };

    const focusable = () => Array.from(root.querySelectorAll<HTMLElement>('button:not([hidden]), video:not([hidden])'))
        .filter((element) => !(element as HTMLButtonElement).disabled && !element.closest('[hidden]'));

    const activeMedia = (): HTMLElement => (video && !video.hidden ? video : image);

    const resetMediaPosition = () => {
        for (const element of [image, video]) {
            if (!element) continue;
            element.style.transition = reducedMotion ? 'none' : 'transform 0.18s ease, opacity 0.18s ease';
            element.style.transform = '';
            element.style.opacity = '';
        }
    };

    const update = () => {
        const trigger = triggers[index];
        if (!trigger) return;

        const isVideo = trigger.dataset.lightboxType === 'video';
        const url = trigger.dataset.lightbox ?? '';

        if (isVideo && video) {
            image.hidden = true;
            video.hidden = false;
            video.src = url;
            video.setAttribute('aria-label', trigger.dataset.lightboxAlt ?? '');
            video.load();
        } else {
            if (video) {
                video.pause();
                video.hidden = true;
                video.removeAttribute('src');
                video.load();
            }
            image.hidden = false;
            image.src = url;
            image.alt = trigger.dataset.lightboxAlt ?? '';
        }

        resetMediaPosition();
        if (counter) {
            counter.hidden = triggers.length < 2;
            counter.textContent = triggers.length > 1 ? `${index + 1} / ${triggers.length}` : '';
        }
        if (previous) previous.hidden = triggers.length < 2;
        if (next) next.hidden = triggers.length < 2;
        if (divider) divider.hidden = triggers.length < 2;
    };

    const startSwipe = (event: TouchEvent) => {
        if (event.touches.length !== 1 || triggers.length < 2) return;

        touchStartX = event.touches[0].clientX;
        touchStartY = event.touches[0].clientY;
        touchDeltaX = 0;
        trackingSwipe = true;
        activeMedia().style.transition = 'none';
    };

    const moveSwipe = (event: TouchEvent) => {
        if (!trackingSwipe || event.touches.length !== 1) return;

        const deltaX = event.touches[0].clientX - touchStartX;
        const deltaY = event.touches[0].clientY - touchStartY;

        if (Math.abs(deltaY) > Math.abs(deltaX)) {
            touchDeltaX = 0;
            return;
        }

        touchDeltaX = deltaX;
        if (!reducedMotion && Math.abs(deltaX) > 6) {
            const media = activeMedia();
            media.style.transform = `translateX(${deltaX * 0.35}px)`;
            media.style.opacity = String(Math.max(0.55, 1 - Math.abs(deltaX) / 600));
        }
    };

    const endSwipe = () => {
        if (!trackingSwipe) return;

        trackingSwipe = false;
        if (Math.abs(touchDeltaX) > 50) {
            step(touchDeltaX > 0 ? -1 : 1);
        }
        touchDeltaX = 0;
        resetMediaPosition();
    };

    const open = (trigger: HTMLElement) => {
        triggers = Array.from(document.querySelectorAll<HTMLElement>('[data-lightbox]'));
        index = triggers.indexOf(trigger);
        if (index < 0) return;

        lastFocus = trigger;
        root.hidden = false;
        root.setAttribute('aria-hidden', 'false');
        document.body.classList.add('lightbox-open');
        setBackgroundInert(true);
        update();
        closeButton?.focus();
    };

    const close = () => {
        root.hidden = true;
        root.setAttribute('aria-hidden', 'true');
        document.body.classList.remove('lightbox-open');
        setBackgroundInert(false);
        image.src = EMPTY_IMAGE;
        image.alt = '';
        if (video) {
            video.pause();
            video.removeAttribute('src');
            video.hidden = true;
            video.load();
        }
        lastFocus?.focus();
    };

    const step = (delta: number) => {
        if (triggers.length < 2) return;
        index = (index + delta + triggers.length) % triggers.length;
        update();
    };

    root.addEventListener('touchstart', startSwipe, { passive: true, signal });
    root.addEventListener('touchmove', moveSwipe, { passive: true, signal });
    root.addEventListener('touchend', endSwipe, { passive: true, signal });
    root.addEventListener('touchcancel', endSwipe, { passive: true, signal });

    document.addEventListener('click', (event) => {
        const target = event.target as HTMLElement;
        const trigger = target.closest<HTMLElement>('[data-lightbox]');

        if (trigger) {
            event.preventDefault();
            open(trigger);
            return;
        }

        if (target.closest('[data-lightbox-close]')) close();
        else if (target.closest('[data-lightbox-prev]')) step(-1);
        else if (target.closest('[data-lightbox-next]')) step(1);
    }, { signal });

    document.addEventListener('keydown', (event) => {
        if (root.hidden) return;

        if (event.key === 'Tab') {
            const items = focusable();
            if (!items.length) return;

            const first = items[0];
            const last = items[items.length - 1];
            const active = document.activeElement;
            const inside = root.contains(active);

            if (event.shiftKey && (active === first || !inside)) {
                event.preventDefault();
                last.focus();
            } else if (!event.shiftKey && (active === last || !inside)) {
                event.preventDefault();
                first.focus();
            }
            return;
        }

        if (video && document.activeElement === video && (event.key === 'ArrowLeft' || event.key === 'ArrowRight')) {
            return;
        }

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
    }, { signal });
}
