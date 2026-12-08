/**
 * Custom 404 page: translations and document title.
 */

import * as i18n from './i18n.js';
import './back-to-top.js';

i18n.init();
document.title = i18n.t('meta.notFoundTitle');

i18n.onChange(() => {
    document.title = i18n.t('meta.notFoundTitle');
});
