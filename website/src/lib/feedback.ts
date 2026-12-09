import { pluginRepo, repoUrl, type CatalogItem } from './catalog';

export type FeedbackKind = 'bug' | 'feature';

/**
 * Builds a link that opens a new GitHub issue without pre-filling its body.
 *
 * @param item catalog item
 * @param kind feedback kind
 * @returns GitHub issue URL
 */
export function feedbackUrl(item: CatalogItem, kind: FeedbackKind): string {
    const repo = pluginRepo(item);
    const isMainRepository = repo.owner.toLowerCase() === 'brov3r'
        && repo.name.toLowerCase() === 'avrixplugins';
    const params = new URLSearchParams({
        title: `[${item.plugin.name}] `
    });

    if (isMainRepository) {
        params.set('template', kind === 'bug' ? 'bug_report.md' : 'feature_request.md');
    }

    return `${repoUrl(repo)}/issues/new?${params.toString()}`;
}
