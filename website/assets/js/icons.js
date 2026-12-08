/**
 * Icon helpers backed by the Iconify icon web component (Lucide set).
 *
 * The component script is loaded from the Iconify CDN in each page. It
 * upgrades <iconify-icon> elements even when they are inserted later.
 */

const ICON_MAP = {
    tag: 'tag',
    calendar: 'calendar',
    user: 'user',
    license: 'badge-check',
    download: 'download',
    external: 'external-link',
    details: 'arrow-right',
    browse: 'layout-grid',
    releases: 'rotate-ccw-clock',
    bug: 'circle-exclamation-point',
    feature: 'lightbulb',
    client: 'monitor',
    server: 'server',
    both: 'layers',
    example: 'package',
    other: 'circle-question-mark',
    source: 'github'
};

/**
 * Returns an Iconify element for a semantic icon name.
 *
 * @param {string} name semantic icon name
 * @param {string} className optional extra CSS classes
 * @returns {string} icon markup
 */
export function icon(name, className = '') {
    const iconName = ICON_MAP[name] || name;
    const classes = className ? `icon ${className}` : 'icon';

    return `<iconify-icon icon="lucide:${iconName}" class="${classes}" aria-hidden="true"></iconify-icon>`;
}
