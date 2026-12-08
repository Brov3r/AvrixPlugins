/**
 * Static site configuration and GitHub repository resolution.
 */

export const LANG_STORAGE_KEY = 'avrix-plugins:lang';
export const RELEASES_CACHE_PREFIX = 'avrix-plugins:releases:v1:';
export const TREE_CACHE_PREFIX = 'avrix-plugins:tree:v1:';
export const PLUGINS_CACHE_PREFIX = 'avrix-plugins:modules:v1:';
export const RELEASES_CACHE_TTL = 10 * 60 * 1000;
export const API_VERSION = '2022-11-28';

export const DEFAULT_REPO = { owner: 'Brov3r', name: 'AvrixPlugins' };
export const AVRIX_REPO = { owner: 'Brov3r', name: 'Avrix' };
export const AVRIX_API_REPO = { owner: 'Brov3r', name: 'Avrix-API' };

export const AVRIX_URL = 'https://github.com/Brov3r/Avrix';
export const AVRIX_API_URL = 'https://github.com/Brov3r/Avrix-API';
export const LOADER_RELEASES_URL = 'https://github.com/Brov3r/Avrix/releases';
export const API_RELEASES_URL = 'https://github.com/Brov3r/Avrix-API/releases';
export const STEAM_URL = 'https://store.steampowered.com/app/108600/Project_Zomboid/';
export const JAVA_DOWNLOAD_URL = 'https://www.oracle.com/java/technologies/downloads/';

export function repoUrl(repo) {
    return `https://github.com/${repo.owner}/${repo.name}`;
}

export function licenseUrl(repo) {
    return `${repoUrl(repo)}/blob/main/LICENSE`;
}

export function sourceUrl(repo, path) {
    return `${repoUrl(repo)}/tree/main/${path}`;
}

export function rawUrl(repo, path) {
    return `https://raw.githubusercontent.com/${repo.owner}/${repo.name}/HEAD/${path}`;
}

/**
 * Resolves the repository that provides releases.
 *
 * When the site is served from a GitHub project page (owner.github.io/repo),
 * the owner and repository are taken from the URL so that forks work without
 * editing the manifest. Any other host, including a custom domain, uses the
 * manifest value.
 *
 * @param {{owner?: string, name?: string}} declared repository declared in the manifest
 * @returns {{owner: string, name: string}} repository used for API and links
 */
export function resolveRepo(declared = {}) {
    const fallback = { ...DEFAULT_REPO, ...declared };
    const host = window.location.hostname;
    const isGitHubProjectPage = /^[a-z0-9-]+\.github\.io$/i.test(host);

    if (isGitHubProjectPage) {
        const owner = host.split('.')[0];
        const name = window.location.pathname.split('/').filter(Boolean)[0] || fallback.name;
        return { owner, name };
    }

    return { owner: fallback.owner, name: fallback.name };
}
