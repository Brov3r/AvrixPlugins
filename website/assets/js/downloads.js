/**
 * Resolves download buttons to the latest JAR of a GitHub repository.
 */

import { AVRIX_API_REPO, AVRIX_REPO, API_RELEASES_URL, LOADER_RELEASES_URL } from './config.js';
import { loadLiveCatalog } from './catalog-model.js';
import { fetchReleases, latestReleaseWithJar, versionOf } from './github.js';
import { icon } from './icons.js';
import { loadSnapshot } from './snapshot.js';
import { loadSources } from './sources.js';

const TARGETS = [
    {
        key: 'loader',
        linkSelector: '[data-loader-download]',
        versionSelector: '[data-loader-version]',
        fileVersionSelector: '[data-loader-file-version]',
        repo: AVRIX_REPO,
        fallback: LOADER_RELEASES_URL
    },
    {
        key: 'api',
        linkSelector: '[data-api-download]',
        versionSelector: '[data-api-version]',
        fileVersionSelector: '[data-api-file-version]',
        repo: AVRIX_API_REPO,
        fallback: API_RELEASES_URL
    }
];

/**
 * Points every marked download button at the latest release JAR.
 *
 * Buttons keep their releases-page fallback when the API is unavailable.
 */
export async function hydrateDownloadLinks() {
    await Promise.all(TARGETS.map(hydrate));
}

async function hydrate(target) {
    const links = Array.from(document.querySelectorAll(target.linkSelector));
    if (!links.length) return;

    for (const link of links) {
        if (!link.querySelector('.btn-icon')) {
            link.insertAdjacentHTML('afterbegin', icon('download', 'btn-icon'));
        }
    }

    const apply = (version, url) => {
        for (const link of links) {
            link.href = url;
            link.setAttribute('download', '');
            link.title = version ? `v${version}` : '';
        }

        document.querySelectorAll(target.versionSelector).forEach((element) => {
            element.textContent = version ? `v${version}` : '';
        });
        document.querySelectorAll(target.fileVersionSelector).forEach((element) => {
            if (version) element.textContent = version;
        });
    };

    const snapshot = await loadSnapshot();
    const external = snapshot?.externals?.[target.key];
    if (external?.url) {
        apply(external.version || '', external.url);
        return;
    }

    try {
        const releases = await fetchReleases(target.repo);
        const latest = latestReleaseWithJar(releases);
        if (!latest) return;

        apply(versionOf(latest.release), latest.jar.url);
    } catch (error) {
        console.warn(
            `Could not resolve the latest release for ${target.repo.owner}/${target.repo.name}`,
            error
        );

        for (const link of links) {
            link.href = target.fallback;
            link.removeAttribute('download');
        }
    }
}

/**
 * Fills example plugin versions in the installation folder tree.
 *
 * The defaults stay in place when a plugin has no published release yet.
 */
export async function hydrateExampleVersions() {
    const elements = Array.from(document.querySelectorAll('[data-plugin-version]'));
    if (!elements.length) return;

    try {
        const snapshot = await loadSnapshot();
        let items = snapshot?.items;

        if (!items) {
            const sources = await loadSources();
            const live = await loadLiveCatalog(sources);
            items = live.items;
        }

        const versions = new Map(items.map((item) => [
            item.id,
            item.latest ? versionOf(item.latest) : ''
        ]));

        for (const element of elements) {
            const version = versions.get(element.dataset.pluginVersion);
            if (version) element.textContent = version;
        }
    } catch (error) {
        console.warn('Could not resolve example plugin versions', error);
    }
}
