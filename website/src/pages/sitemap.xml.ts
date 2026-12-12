import type { APIRoute } from 'astro';

import { getSnapshot, pluginRoute } from '../lib/catalog';
import { escapeXml } from '../lib/html';
import { LOCALES, localePath } from '../lib/i18n';

/**
 * Generates the sitemap from the catalog snapshot at build time.
 */
export const GET: APIRoute = ({ site, url }) => {
    const origin = site ?? new URL(url.origin);
    const snapshot = getSnapshot();
    const entries: Array<{ loc: string; lastmod?: string; priority: string }> = [];
    const lastPublished = (dates: Array<string | undefined>): string | undefined => {
        const timestamps = dates.filter((value): value is string => Boolean(value))
            .map((value) => Date.parse(value))
            .filter((value) => Number.isFinite(value) && value <= Date.now());
        return timestamps.length ? new Date(Math.max(...timestamps)).toISOString().slice(0, 10) : undefined;
    };
    const releaseDate = (item: (typeof snapshot.items)[number]): string | undefined => lastPublished([
        item.latest?.publishedAt,
        ...(item.releases || []).map((release) => release.publishedAt)
    ]);
    const catalogDate = lastPublished(snapshot.items.map(releaseDate));

    for (const lang of LOCALES) {
        entries.push({ loc: new URL(localePath(lang, ''), origin).href, lastmod: catalogDate, priority: '1.0' });
        // Build time is not a content modification date; omit unknown dates.
        entries.push({ loc: new URL(localePath(lang, 'install/'), origin).href, priority: '0.8' });
        entries.push({ loc: new URL(localePath(lang, 'developers/'), origin).href, priority: '0.8' });
        entries.push({ loc: new URL(localePath(lang, 'faq/'), origin).href, priority: '0.8' });

        for (const item of snapshot.items) {
            entries.push({
                loc: new URL(localePath(lang, pluginRoute(item)), origin).href,
                lastmod: releaseDate(item),
                priority: '0.7'
            });
        }
    }

    const body = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">',
        ...entries.map((entry) => (
            `  <url><loc>${escapeXml(entry.loc)}</loc>${entry.lastmod ? `<lastmod>${entry.lastmod}</lastmod>` : ''}<priority>${entry.priority}</priority></url>`
        )),
        '</urlset>',
        ''
    ].join('\n');

    return new Response(body, {
        headers: { 'Content-Type': 'application/xml; charset=utf-8' }
    });
};
