/**
 * Lightweight sprite references shared by server and browser renderers.
 *
 * Geometry and library imports belong to icon-definitions.ts, which is only
 * used by the prerendered sprite endpoint.
 */
import { esc } from './html';

export type { IconDefinition } from './icon-definitions';

const FILLED_ICON_NAMES = [
    'steam', 'discord', 'github', 'reddit', 'telegram', 'x-twitter'
] as const;

const STROKE_ICON_NAMES = [
    'share-2', 'download', 'layout-grid', 'rows-3', 'arrow-right', 'arrow-left',
    'arrow-up-down', 'arrow-up-right', 'external-link', 'search', 'filter',
    'chevron-down', 'chevron-right', 'tag', 'calendar', 'user', 'badge-check',
    'hard-drive', 'fingerprint', 'copy', 'check', 'info', 'book-open', 'image',
    'video', 'newspaper', 'shield-check', 'wrench', 'link', 'bug', 'lightbulb',
    'monitor', 'server', 'layers', 'package', 'circle-help', 'sparkles', 'zap',
    'folder', 'gamepad', 'coffee', 'alert-triangle', 'x', 'menu', 'globe',
    'arrow-up', 'shield', 'cpu', 'terminal', 'disc', 'scale', 'message-square',
    'file-archive', 'code', 'rocket', 'list-checks', 'list-ordered', 'circle-check',
    'clock', 'refresh-cw', 'rotate-ccw', 'puzzle', 'play', 'power', 'flame', 'star'
] as const;

/** Semantic keys shared by the client registry and build-time definitions. */
export type IconName = (typeof FILLED_ICON_NAMES)[number] | (typeof STROKE_ICON_NAMES)[number];

const ICON_NAMES = new Set<string>([...FILLED_ICON_NAMES, ...STROKE_ICON_NAMES]);
const FILLED_ICONS = new Set<string>(FILLED_ICON_NAMES);
const FALLBACK_ICON: IconName = 'circle-help';

/**
 * Returns an accessible-hidden SVG reference to the static icon sprite.
 *
 * The referenced symbol supplies its viewport and currentColor paint, so
 * external CSS sizing and no-JS rendering do not require duplicated geometry.
 *
 * @param name semantic icon key; unknown keys use circle-help
 * @param className CSS classes controlling size, color and other presentation
 * @param strokeWidth outline width in the symbol's 24-unit viewport
 * @returns SVG markup with a BASE_URL-aware external use reference
 */
export function iconMarkup(name: string, className = 'size-4', strokeWidth = 2): string {
    const key = ICON_NAMES.has(name) ? name : FALLBACK_ICON;
    const base = (import.meta.env.BASE_URL || '/').replace(/\/+$/, '');
    const href = `${base}/icons.svg#icon-${key}`;
    const width = Number.isFinite(strokeWidth) && strokeWidth >= 0 ? strokeWidth : 2;
    const style = width !== 2 && !FILLED_ICONS.has(key) ? ` style="--icon-stroke:${width}"` : '';

    return `<svg class="${esc(className)}" aria-hidden="true"${style}><use href="${esc(href)}"/></svg>`;
}
