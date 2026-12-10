import { freshnessFrom } from './catalog-shared';
import { iconMarkup } from './icons';

const FRESHNESS_SELECTOR = '[data-freshness]';

const ICONS = {
    new: 'sparkles',
    updated: 'refresh-cw'
} as const;

/**
 * Fills server-rendered freshness placeholders using the client clock.
 *
 * Cached HTML only carries the absolute release timestamp, so stale
 * "New"/"Updated" badges never survive a long-lived cache. Placeholders that
 * are no longer fresh are removed.
 *
 * @param root subtree that contains freshness placeholders
 */
export function hydrateFreshnessBadges(root: ParentNode = document): void {
    for (const element of root.querySelectorAll<HTMLElement>(FRESHNESS_SELECTOR)) {
        const kind = freshnessFrom(element.dataset.published, Number(element.dataset.releases ?? 0));

        if (!kind) {
            element.remove();
            continue;
        }

        const label = kind === 'new' ? element.dataset.newLabel : element.dataset.updatedLabel;
        element.className = `badge badge-${kind}`;
        element.hidden = false;
        element.innerHTML = iconMarkup(ICONS[kind], 'size-3');

        const text = document.createElement('span');
        text.textContent = label ?? '';
        element.append(text);
    }
}
