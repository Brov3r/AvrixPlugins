import { releaseCount, versionOf, type CatalogItem, type Release, type ReleaseAsset } from './catalog-shared';
import { readmeIntro } from './plugin-text';

function compactAsset(asset: ReleaseAsset): ReleaseAsset {
    return {
        name: asset.name,
        size: asset.size,
        downloads: asset.downloads,
        url: asset.url
    };
}

function compactLatest(latest: Release): Release {
    const version = versionOf(latest);
    const tagVersion = versionOf({ ...latest, assets: [] });
    const versionAsset = !tagVersion && version
        ? latest.assets.find((asset) => versionOf({ ...latest, assets: [asset] }) === version)
        : undefined;

    return {
        tag: latest.tag,
        name: latest.name,
        body: '',
        publishedAt: latest.publishedAt,
        prerelease: latest.prerelease,
        htmlUrl: latest.htmlUrl,
        assets: versionAsset ? [compactAsset(versionAsset)] : []
    };
}

/**
 * Projects a full catalog item into locale-independent card and download data.
 *
 * Release bodies and history are omitted from this index; the detail endpoint
 * remains the source of release notes and checksums. The input is not modified.
 *
 * @param item original full or already compact catalog item
 * @returns independent card data with the original release count and README introduction
 */
export function compactCard(item: CatalogItem): CatalogItem {
    const plugin = item.plugin;
    const metadata = plugin.metadata;

    return {
        id: item.id,
        plugin: {
            id: plugin.id,
            name: plugin.name,
            side: plugin.side,
            glyph: plugin.glyph,
            color: plugin.color,
            icon: plugin.icon,
            categories: plugin.categories?.slice(),
            repo: plugin.repo ? { owner: plugin.repo.owner, name: plugin.repo.name } : plugin.repo,
            metadataRef: plugin.metadataRef,
            readmePath: plugin.readmePath,
            readmeIntro: readmeIntro(item),
            metadata: metadata ? {
                id: metadata.id,
                authors: metadata.authors?.slice(),
                license: metadata.license,
                dependencies: metadata.dependencies ? { ...metadata.dependencies } : undefined
            } : undefined
        },
        releaseCount: releaseCount(item),
        releases: [],
        latest: item.latest ? compactLatest(item.latest) : null,
        jar: item.jar ? compactAsset(item.jar) : null,
        downloads: item.downloads,
        totalDownloads: item.totalDownloads
    };
}
