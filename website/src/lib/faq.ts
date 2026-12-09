export interface FaqGroup {
    id: string;
    titleKey: string;
    items: string[];
}

export const FAQ_GROUPS: FaqGroup[] = [
    {
        id: 'start',
        titleKey: 'faq.categories.start',
        items: ['what', 'java', 'manual', 'dependencies', 'uninstall', 'openSource']
    },
    {
        id: 'plugins',
        titleKey: 'faq.categories.plugins',
        items: ['workshop', 'approval', 'disable']
    },
    {
        id: 'compat',
        titleKey: 'faq.categories.compat',
        items: ['multiplayer', 'coop', 'saves', 'conflicts', 'macos']
    },
    {
        id: 'trouble',
        titleKey: 'faq.categories.trouble',
        items: ['notLoading']
    }
];

export const FAQ_ITEMS = FAQ_GROUPS.flatMap((group) => group.items);

export const HOME_FAQ_ITEMS = ['what', 'manual', 'workshop', 'saves'];
