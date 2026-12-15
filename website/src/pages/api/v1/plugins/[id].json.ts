import type { APIRoute } from 'astro';
import { getSnapshot } from '../../../../lib/catalog';
import type { CatalogItem } from '../../../../lib/catalog-shared';
import { pluginDetails } from '../../../../lib/plugin-api';

const SAFE_ID = /^[\p{L}\p{N}_-][\p{L}\p{M}\p{N}_.-]*$/u;
const RESERVED_WINDOWS_STEM = /^(?:con|prn|aux|nul|com[1-9]|lpt[1-9])(?:\.|$)/i;

export const prerender = true;

/**
 * Generates one static route per public plugin and passes its catalog item to GET.
 *
 * @returns static route entries for every public plugin
 * @throws Error when a plugin identifier is not a safe filename segment
 */
export function getStaticPaths() {
    return getSnapshot().items.map((item) => {
        if (!SAFE_ID.test(item.id) || RESERVED_WINDOWS_STEM.test(item.id)) {
            throw new Error(`Unsafe plugin id for a static plugin endpoint: ${item.id}`);
        }

        return { params: { id: item.id }, props: { item } };
    });
}

/**
 * Serves the public detail JSON for the plugin selected by the static path.
 *
 * @returns HTTP response containing the plugin detail as JSON
 */
export const GET: APIRoute<{ item: CatalogItem }> = ({ props }) => new Response(JSON.stringify(pluginDetails(props.item)), {
    headers: { 'Content-Type': 'application/json; charset=utf-8' }
});
