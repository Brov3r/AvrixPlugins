/**
 * Shared HTML fragments for plugin cards and the detail page.
 */

import * as i18n from './i18n.js';
import { versionOf } from './github.js';
import { icon } from './icons.js';
import { esc } from './util.js';

const KNOWN_SIDES = ['client', 'server', 'both'];

/**
 * Returns a CSS-safe accent color for a plugin.
 *
 * @param {object} plugin manifest plugin
 * @returns {string} hex color
 */
export function accentOf(plugin) {
    const color = String(plugin?.color || '');
    return /^#[0-9a-f]{3,8}$/i.test(color) ? color : '#ff5c4d';
}

/**
 * Returns a known side identifier for styling.
 *
 * @param {object} plugin manifest plugin
 * @returns {string} one of client, server, example or other
 */
export function sideOf(plugin) {
    return KNOWN_SIDES.includes(plugin?.side) ? plugin.side : 'other';
}

/**
 * Returns a letter shown in the plugin icon tile.
 *
 * @param {object} plugin manifest plugin
 * @returns {string} escaped glyph
 */
export function glyphOf(plugin) {
    const glyph = plugin?.glyph || String(plugin?.name || '?').charAt(0).toUpperCase();
    return esc(glyph);
}

/**
 * Renders a metadata label with a small icon.
 *
 * @param {string} name icon name
 * @param {string} text label text
 * @returns {string} label markup
 */
export function labelWithIcon(name, text) {
    return `${icon(name, 'meta-icon')}<span>${esc(text)}</span>`;
}

/**
 * Renders the localized side badge.
 *
 * @param {object} plugin manifest plugin
 * @returns {string} badge markup
 */
export function sideBadge(plugin) {
    const side = sideOf(plugin);
    return `<span class="badge badge--${side}">${icon(side, 'badge-icon')}<span>${esc(i18n.t(`badge.${side}`))}</span></span>`;
}

/**
 * Renders a pre-release badge when the latest release is not stable.
 *
 * @param {object} item catalog item
 * @returns {string} badge markup or an empty string
 */
export function preBadge(item) {
    return item.latest?.prerelease
        ? `<span class="badge badge--pre">${esc(i18n.t('card.preRelease'))}</span>`
        : '';
}

/**
 * Renders a New or Updated badge for recently published releases.
 *
 * New is used for the first release, Updated for later releases. Releases
 * older than seven days do not get a badge.
 *
 * @param {object} item catalog item
 * @returns {string} badge markup or an empty string
 */
export function freshnessBadge(item) {
    const published = item.latest?.publishedAt;
    if (!published) return '';

    const date = new Date(published);
    if (Number.isNaN(date.getTime())) return '';

    const age = Date.now() - date.getTime();
    if (age < 0 || age > 7 * 24 * 60 * 60 * 1000) return '';

    const isNew = item.releases.length <= 1;
    const type = isNew ? 'new' : 'updated';
    const key = isNew ? 'badge.new' : 'badge.updated';

    return `<span class="badge badge--${type}">${esc(i18n.t(key))}</span>`;
}

/**
 * Renders the primary download button or a disabled placeholder.
 *
 * @param {object} item catalog item
 * @returns {string} button markup
 */
export function downloadButton(item) {
    if (!item.jar) {
        return `<span class="btn btn--disabled" aria-disabled="true">${esc(i18n.t('card.noRelease'))}</span>`;
    }

    const version = versionOf(item.latest);
    const meta = version ? `<span class="btn__meta">v${esc(version)}</span>` : '';

    return `<a class="btn btn--solid" href="${esc(item.jar.url)}" download>${icon('download', 'btn-icon')}<span>${esc(i18n.t('card.download'))}</span>${meta}</a>`;
}
