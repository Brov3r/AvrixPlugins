import type { CatalogItem } from './catalog-shared';
import { pluginDependencies } from './dependencies';

/**
 * Collects actual release JAR names and transitive required dependencies.
 * Runtime dependencies are provided by the game and loader, not plugin JARs.
 *
 * @param roots plugins chosen for the example
 * @param catalog available release snapshot
 * @returns unique JAR names and IDs whose required JAR is unavailable
 */
export function collectInstallationJars(
    roots: CatalogItem[],
    catalog: CatalogItem[]
): { files: string[]; missing: string[] } {
    const files = new Set<string>();
    const missing = new Set<string>();
    for (const root of roots) {
        for (const dependency of pluginDependencies(root, catalog)) {
            if (dependency.item?.jar?.name) {
                files.add(dependency.item.jar.name);
            } else {
                missing.add(dependency.id);
            }
        }
        if (root.jar?.name) files.add(root.jar.name);
        else missing.add(root.id);
    }
    return { files: [...files], missing: [...missing] };
}

/**
 * Formats the manual installation directory using real plugin asset names.
 *
 * @param root installation folder name
 * @param loader loader release asset name
 * @param files unique plugin release asset names
 * @param executable vanilla executable or startup script beside the loader
 * @returns display-only directory tree
 */
export function installationTree(root: string, loader: string, files: string[], executable: string): string {
    return [
        `${root}/`,
        `├── ${loader}`,
        '├── plugins/',
        ...files.map((file, index) => `│   ${index === files.length - 1 ? '└──' : '├──'} ${file}`),
        `└── ${executable}`
    ].join('\n');
}
