/**
 * Installation guide: translations and latest-release download buttons.
 */

import * as i18n from './i18n.js';
import './back-to-top.js';
import { hydrateDownloadLinks, hydrateExampleVersions } from './downloads.js';
import { setJsonLd, updateSeo } from './seo.js';

i18n.init();

const applySeo = () => {
    updateSeo({
        title: i18n.t('meta.installTitle'),
        description: i18n.t('install.lead').replace(/<[^>]+>/g, ''),
        url: `${window.location.origin}${window.location.pathname}`
    });
    setJsonLd('install-jsonld', {
        '@context': 'https://schema.org',
        '@type': 'HowTo',
        name: i18n.t('install.title'),
        step: ['install.step1', 'install.step2', 'install.step3'].map((key, index) => ({
            '@type': 'HowToStep',
            position: index + 1,
            text: i18n.t(key).replace(/<[^>]+>/g, '')
        }))
    });
};

applySeo();
document.title = i18n.t('meta.installTitle');

i18n.onChange(() => {
    document.title = i18n.t('meta.installTitle');
    applySeo();
});

hydrateDownloadLinks();
hydrateExampleVersions();
