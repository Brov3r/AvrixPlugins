import { lstat, readdir } from 'node:fs/promises';
import { join, relative, sep } from 'node:path';
import { fileURLToPath } from 'node:url';

const distPath = fileURLToPath(new URL('../dist/', import.meta.url));
const TOTAL_WARNING_BYTES = 700_000_000;
const TOTAL_LIMIT_BYTES = 1_000_000_000;
const PAGE_AVERAGE_WARNING_BYTES = 60_000;
const PLUGIN_PAGE = /^(?:[^/]+\/)?plugins\/[^/]+\/index\.html$/;

async function measureDist() {
    if (!(await lstat(distPath)).isDirectory()) {
        throw new Error('website/dist must be a directory, not a symbolic link.');
    }

    const directories = [distPath];
    let totalBytes = 0;
    let files = 0;
    let pageBytes = 0;
    let pages = 0;
    let maximumPageBytes = 0;

    // Await every filesystem operation to keep the number of open handles bounded.
    while (directories.length) {
        const directory = directories.pop();
        const entries = await readdir(directory, { withFileTypes: true });

        for (const entry of entries) {
            const path = join(directory, entry.name);
            if (entry.isDirectory()) {
                directories.push(path);
                continue;
            }

            const publishedPath = relative(distPath, path).split(sep).join('/');
            const file = await lstat(path);
            // Never follow links outside dist or silently omit published entries.
            if (!file.isFile()) {
                throw new Error(`Unsupported published entry: ${publishedPath} (expected a regular file).`);
            }

            totalBytes += file.size;
            files += 1;
            if (PLUGIN_PAGE.test(publishedPath)) {
                pageBytes += file.size;
                pages += 1;
                maximumPageBytes = Math.max(maximumPageBytes, file.size);
            }
        }
    }

    return { totalBytes, files, pages, maximumPageBytes, averagePageBytes: pages ? pageBytes / pages : 0 };
}

try {
    const { totalBytes, files, pages, averagePageBytes, maximumPageBytes } = await measureDist();
    console.log(`[size] Published website/dist: ${totalBytes} uncompressed bytes in ${files} files.`);
    console.log(`[size] Plugin pages: ${pages}; average: ${averagePageBytes.toFixed(2)} bytes; maximum: ${maximumPageBytes} bytes.`);
    console.log(`[size] Thresholds: total warning > ${TOTAL_WARNING_BYTES} bytes; GitHub Pages error > ${TOTAL_LIMIT_BYTES} bytes; average plugin page warning > ${PAGE_AVERAGE_WARNING_BYTES} bytes.`);

    if (totalBytes > TOTAL_WARNING_BYTES) {
        console.warn(`[size] WARNING: Published size exceeds ${TOTAL_WARNING_BYTES} bytes.`);
    }
    if (averagePageBytes > PAGE_AVERAGE_WARNING_BYTES) {
        console.warn(`[size] WARNING: Average plugin page size exceeds ${PAGE_AVERAGE_WARNING_BYTES} bytes.`);
    }
    if (totalBytes > TOTAL_LIMIT_BYTES) {
        console.error(`[size] ERROR: Published size exceeds the GitHub Pages limit of ${TOTAL_LIMIT_BYTES} bytes.`);
        process.exitCode = 1;
    }
} catch (error) {
    console.error(`[size] ERROR: Could not measure website/dist: ${error instanceof Error ? error.message : String(error)}`);
    process.exitCode = 1;
}
