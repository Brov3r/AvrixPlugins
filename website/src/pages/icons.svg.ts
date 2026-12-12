import type { APIRoute } from 'astro';

import { renderIconSprite } from '../lib/icon-definitions';

/** Emit one static, same-origin sprite shared by every page and locale. */
export const prerender = true;

/**
 * Serves the icon symbols as SVG XML for native, no-JS use references.
 */
export const GET: APIRoute = () => new Response(renderIconSprite(), {
    headers: { 'Content-Type': 'image/svg+xml; charset=utf-8' }
});
