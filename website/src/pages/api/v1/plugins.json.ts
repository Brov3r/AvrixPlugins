import type { APIRoute } from 'astro';
import { getSnapshot } from '../../../lib/catalog';
import { pluginSummary } from '../../../lib/plugin-api';

export const prerender = true;

/**
 * Serves the v1 JSON list of public plugins with snapshot freshness metadata.
 *
 * @returns HTTP response containing the plugin summaries as JSON
 */
export const GET: APIRoute = () => {
    const snapshot = getSnapshot();

    return new Response(JSON.stringify({
        generatedAt: snapshot.generatedAt ?? null,
        stale: snapshot.stale ?? false,
        items: snapshot.items.map(pluginSummary)
    }), {
        headers: { 'Content-Type': 'application/json; charset=utf-8' }
    });
};
