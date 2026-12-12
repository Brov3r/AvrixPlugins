import { readFileSync } from 'node:fs';

import { defineConfig } from 'astro/config';
import tailwindcss from '@tailwindcss/vite';

const localeConfig = JSON.parse(
    readFileSync(new URL('./src/i18n/locales.json', import.meta.url), 'utf8')
);

/**
 * Resolves the public origin and base path for the deployment.
 *
 * GitHub Pages serves project sites from /<repository>/ while user sites and
 * custom domains live at the root. SITE_URL may contain the full base path.
 */
function resolveDeployment() {
    const explicit = process.env.SITE_URL?.trim();
    if (explicit) {
        const url = new URL(explicit);
        return {
            site: url.origin,
            base: url.pathname === '/' ? '/' : url.pathname.replace(/\/+$/, '')
        };
    }

    const repository = process.env.GITHUB_REPOSITORY || '';
    const [owner, name] = repository.split('/');

    if (owner && name) {
        const isUserSite = name.toLowerCase().endsWith('.github.io');
        return {
            site: isUserSite
                ? `https://${name.toLowerCase()}`
                : `https://${owner.toLowerCase()}.github.io`,
            base: isUserSite ? '/' : `/${name}`
        };
    }

    return { site: 'http://localhost:4321', base: '/' };
}

const deployment = resolveDeployment();

export default defineConfig({
    site: deployment.site,
    base: deployment.base,
    trailingSlash: 'always',
    prefetch: {
        prefetchAll: true,
        defaultStrategy: 'tap'
    },
    i18n: {
        locales: Object.keys(localeConfig.locales),
        defaultLocale: localeConfig.defaultLocale,
        routing: {
            prefixDefaultLocale: false
        }
    },
    vite: {
        build: {
            // Share flag assets and processed Astro scripts instead of repeating them in HTML.
            assetsInlineLimit: 0
        },
        plugins: [tailwindcss()]
    }
});
