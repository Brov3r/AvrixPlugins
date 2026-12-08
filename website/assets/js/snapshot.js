/**
 * Loads the generated catalog snapshot when it is available.
 *
 * The snapshot is produced by scripts/build-catalog.mjs during the GitHub
 * Pages deployment. Local development falls back to live GitHub API access
 * when the file does not exist.
 */

let cached;
let request;

/**
 * Returns the catalog snapshot or null when it is unavailable.
 *
 * @returns {Promise<object|null>} parsed snapshot
 */
export async function loadSnapshot() {
    if (cached !== undefined) return cached;
    if (request) return request;

    request = (async () => {
        try {
            const response = await fetch('data/catalog.json', { cache: 'no-cache' });
            if (!response.ok) {
                cached = null;
                return null;
            }

            const data = await response.json();
            if (!data || !Array.isArray(data.items) || !data.stats) {
                cached = null;
                return null;
            }

            cached = data;
            return data;
        } catch (error) {
            cached = null;
            return null;
        }
    })();

    return request;
}
