import type { APIRoute } from 'astro';
import { getSnapshot } from '../../lib/catalog';
import { compactCard } from '../../lib/catalog-cards';

export const prerender = true;

/**
 * Generates one locale-independent catalog containing only card and download data.
 */
export const GET: APIRoute = () => new Response(JSON.stringify({
    items: getSnapshot().items.map(compactCard)
}), {
    headers: { 'Content-Type': 'application/json; charset=utf-8' }
});
