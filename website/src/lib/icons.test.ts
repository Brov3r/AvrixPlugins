import type { APIContext } from 'astro';
import { Download } from 'lucide';
import { siGithub } from 'simple-icons';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ICONS, renderIconSprite } from './icon-definitions';
import { escapeXml } from './html';
import { iconMarkup } from './icons';
import { GET, prerender } from '../pages/icons.svg';

afterEach(() => {
    vi.unstubAllEnvs();
});

describe('icon references', () => {
    it.each([
        ['/', '/icons.svg#icon-download'],
        ['/AvrixPlugins/', '/AvrixPlugins/icons.svg#icon-download'],
        ['/AvrixPlugins', '/AvrixPlugins/icons.svg#icon-download'],
        ['', '/icons.svg#icon-download']
    ])('resolves the sprite under base %j without changing the icon key', (base, href) => {
        vi.stubEnv('BASE_URL', base);

        expect(iconMarkup('download')).toBe(
            `<svg class="size-4" aria-hidden="true"><use href="${href}"/></svg>`
        );
    });

    it('keeps the normal project-site instance within the compact byte budget', () => {
        vi.stubEnv('BASE_URL', '/AvrixPlugins/');
        const markup = iconMarkup('download');

        expect(Buffer.byteLength(markup, 'utf8')).toBeGreaterThanOrEqual(95);
        expect(Buffer.byteLength(markup, 'utf8')).toBeLessThanOrEqual(105);
        expect(markup).not.toMatch(/<(?:path|circle|rect|line|polyline|polygon)\b/);
    });

    it('preserves size, color and transform classes while escaping attributes', () => {
        const markup = iconMarkup('chevron-right', 'size-5 rotate-180 text-accent" onload="bad');

        expect(markup).toContain('class="size-5 rotate-180 text-accent&quot; onload=&quot;bad"');
        expect(markup).not.toContain('" onload="');
        expect(markup).toContain('aria-hidden="true"');
    });

    it.each(['missing-icon', '', 'constructor', '__proto__', '"><script>bad</script>'])(
        'uses the real fallback symbol for unknown key %j',
        (name) => {
            expect(iconMarkup(name)).toBe(iconMarkup('circle-help'));
        }
    );

    it('passes custom outline widths to the referenced symbol, including zero', () => {
        expect(iconMarkup('download', 'size-6', 3.5))
            .toContain('class="size-6" aria-hidden="true" style="--icon-stroke:3.5"');
        expect(iconMarkup('download', 'size-4', 0)).toContain('style="--icon-stroke:0"');
        expect(iconMarkup('github', 'size-4', 3.5)).not.toContain('style=');
    });

    it.each([Number.NaN, Number.POSITIVE_INFINITY, -1])(
        'uses the default stroke for invalid width %j',
        (width) => {
            expect(iconMarkup('download', 'size-4', width)).toBe(iconMarkup('download'));
        }
    );
});

describe('static icon sprite', () => {
    it('defines every client key exactly once with the same symbol target and viewport', () => {
        const sprite = renderIconSprite();
        const symbols = [...sprite.matchAll(/<symbol id="icon-([^"]+)" viewBox="0 0 24 24"/g)];
        const names = symbols.map((match) => match[1]);

        expect(sprite).toMatch(/^<svg xmlns="http:\/\/www\.w3\.org\/2000\/svg">.*<\/svg>$/);
        expect(names).toHaveLength(Object.keys(ICONS).length);
        expect(new Set(names).size).toBe(names.length);
        for (const name of names) {
            expect(iconMarkup(name)).toContain(`#icon-${name}"`);
        }
        expect(names).toContain('circle-help');
        expect(sprite).not.toMatch(/<(?:script|foreignObject)\b|&(?!(?:amp|lt|gt|quot|apos);)/);
    });

    it('keeps Lucide geometry, rounded strokes and inheritable width and color', () => {
        const sprite = renderIconSprite();
        const symbol = /<symbol id="icon-download"[^>]*>[\s\S]*?<\/symbol>/.exec(sprite)?.[0];

        expect(symbol).toContain('fill="none" stroke="currentColor"');
        expect(symbol).toContain('stroke-width="var(--icon-stroke,2)"');
        expect(symbol).toContain('stroke-linecap="round" stroke-linejoin="round"');
        for (const [tag, attributes] of Download) {
            expect(symbol).toContain(`<${tag} `);
            for (const [name, value] of Object.entries(attributes)) {
                if (value !== undefined) expect(symbol).toContain(`${name}="${escapeXml(String(value))}"`);
            }
        }
    });

    it('renders Simple Icons as currentColor fills rather than outline strokes', () => {
        const symbol = /<symbol id="icon-github"[^>]*>[\s\S]*?<\/symbol>/.exec(renderIconSprite())?.[0];

        expect(symbol).toContain('fill="currentColor" stroke="none"');
        expect(symbol).toContain(`<path d="${escapeXml(siGithub.path)}"/>`);
        expect(symbol).not.toContain('stroke-width=');
    });

    it('prerenders an SVG response usable without a client script or injected sprite', async () => {
        const response = await GET({} as APIContext);

        expect(prerender).toBe(true);
        expect(response.status).toBe(200);
        expect(response.headers.get('Content-Type')).toBe('image/svg+xml; charset=utf-8');
        expect(await response.text()).toBe(renderIconSprite());
    });
});
