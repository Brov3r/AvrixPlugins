/**
 * Catalog sources: first-party repositories and optional topic discovery.
 */

export const DEFAULT_SOURCES = [
    'Brov3r/AvrixPlugins'
];

/**
 * Converts "owner/name" into a repository object.
 *
 * @param {string} slug repository slug
 * @returns {{owner: string, name: string}|null} repository or null
 */
export function repoFromSlug(slug) {
    const match = /^([A-Za-z0-9][A-Za-z0-9-]{0,38})\/([A-Za-z0-9_.-]{1,100})$/.exec(String(slug ?? '').trim());
    if (!match || match[1].endsWith('-') || match[2] === '.' || match[2] === '..') return null;
    return { owner: match[1], name: match[2] };
}

function uniqueRepos(slugs) {
    const seen = new Set();
    const repos = [];

    for (const slug of slugs) {
        const repo = typeof slug === 'string' ? repoFromSlug(slug) : slug;
        if (!repo) continue;

        const key = `${repo.owner}/${repo.name}`.toLowerCase();
        if (seen.has(key)) continue;
        seen.add(key);
        repos.push(repo);
    }

    return repos;
}

/**
 * Loads the source registry used by the live fallback.
 *
 * @returns {Promise<Array<{owner: string, name: string}>>} repositories
 */
export async function loadSources() {
    try {
        const response = await fetch('data/sources.json');
        if (!response.ok) return uniqueRepos(DEFAULT_SOURCES);

        const data = await response.json();
        const repos = uniqueRepos(Array.isArray(data?.sources) ? data.sources : []);
        return repos.length ? repos : uniqueRepos(DEFAULT_SOURCES);
    } catch (error) {
        return uniqueRepos(DEFAULT_SOURCES);
    }
}
