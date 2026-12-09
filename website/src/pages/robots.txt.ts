import type { APIRoute } from 'astro';

/**
 * Generates robots.txt with an absolute sitemap URL for the deployment.
 */
export const GET: APIRoute = ({ site, url }) => {
    const origin = site ?? new URL(url.origin);
    const sitemap = new URL(`${import.meta.env.BASE_URL}sitemap.xml`, origin).href;
    const body = [
        'User-agent: *',
        'Allow: /',
        '',
        `Sitemap: ${sitemap}`,
        ''
    ].join('\n');

    return new Response(body, {
        headers: { 'Content-Type': 'text/plain; charset=utf-8' }
    });
};
