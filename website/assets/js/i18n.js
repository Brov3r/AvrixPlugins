/**
 * Two-language interface dictionary and switching logic.
 */

import { LANG_STORAGE_KEY } from './config.js';

export const LOCALES = ['en', 'ru'];

const DICT = {
    en: {
        'meta.title': 'Avrix Plugins — Project Zomboid plugin catalog',
        'meta.installTitle': 'Install Avrix — Avrix Plugins',
        'meta.notFoundTitle': 'Page not found — Avrix Plugins',
        'skip': 'Skip to the catalog',
        'nav.main': 'Main navigation',
        'nav.catalog': 'Plugins',
        'nav.install': 'Install',
        'nav.github': 'GitHub',
        'nav.lang': 'Language',
        'hero.kicker': 'Avrix plugin catalog',
        'hero.title': 'Plugins that make Project Zomboid <span class="accent">yours</span>.',
        'hero.lead': 'Client-side and server-side plugins for the Avrix loader. Read what each one does and grab the latest JAR straight from GitHub Releases.',
        'hero.browse': 'Browse plugins',
        'hero.loader': 'Get Avrix Loader',
        'stats.plugins': 'Plugins',
        'stats.releases': 'Releases',
        'stats.downloads': 'Downloads',
        'catalog.kicker': 'The catalog',
        'catalog.title': 'Pick a plugin',
        'catalog.lead': 'Each plugin is a single JAR placed in the <code class="path">plugins/</code> folder. Avrix Loader stays in the game or server root, and Avrix API is optional — only some plugins need it.',
        'catalog.search': 'Search plugins…',
        'filter.label': 'Filter plugins',
        'filter.all': 'All',
        'filter.client': 'Client',
        'filter.server': 'Server',
        'filter.both': 'Both',
        'filter.other': 'Other',
        'filter.authorAll': 'All authors',
        'filter.releaseLabel': 'Release status',
        'filter.releaseAll': 'Any status',
        'filter.released': 'Released',
        'filter.unreleased': 'No release',
        'filter.gameVersion': 'Game version',
        'filter.loaderVersion': 'Loader version',
        'filter.anyVersion': 'Any version',
        'filter.reset': 'Reset filters',
        'sort.label': 'Sort by',
        'sort.newest': 'Newest',
        'sort.name': 'Name',
        'sort.downloads': 'Downloads',
        'sort.releases': 'Releases',
        'state.loading': 'Loading the catalog…',
        'state.empty': 'No plugins match your filters yet.',
        'state.error': 'Couldn\'t load releases from GitHub. Download buttons will appear on the next successful request.',
        'state.fatal': 'Couldn\'t load the catalog data. Check the connection and try again.',
        'state.fatalTitle': 'Catalog unavailable',
        'state.retry': 'Try again',
        'card.latest': 'Version',
        'card.updated': 'Updated',
        'card.download': 'Download',
        'card.details': 'Details',
        'card.noRelease': 'No release yet',
        'card.preRelease': 'Pre-release',
        'badge.client': 'Client',
        'badge.server': 'Server',
        'badge.both': 'Both',
        'badge.other': 'Other',
        'badge.new': 'New',
        'badge.updated': 'Updated',
        'source.external': 'External source',
        'detail.back': 'All plugins',
        'detail.about': 'About',
        'detail.documentation': 'Documentation',
        'detail.notes': 'What\'s new',
        'detail.noNotes': 'This release has no description.',
        'detail.releaseNotes': 'Release notes are shown as written in the GitHub release.',
        'detail.requirements': 'Compatibility',
        'detail.install': 'Installation',
        'detail.screenshots': 'Screenshots',
        'detail.allReleases': 'All releases',
        'detail.source': 'Repository',
        'detail.links': 'Links',
        'feedback.title': 'Feedback',
        'feedback.report': 'Report a bug',
        'feedback.request': 'Request a feature',
        'feedback.suggest': 'Suggest a plugin',
        'lightbox.close': 'Close',
        'lightbox.prev': 'Previous screenshot',
        'lightbox.next': 'Next screenshot',
        'backToTop': 'Back to top',
        'detail.version': 'Version',
        'detail.updated': 'Updated',
        'detail.downloads': 'Downloads',
        'detail.releases': 'Releases',
        'detail.file': 'File',
        'detail.size': 'Size',
        'detail.sha256': 'SHA-256',
        'detail.copySha': 'Copy SHA-256',
        'detail.copied': 'Copied',
        'detail.author': 'Author',
        'detail.license': 'License',
        'detail.notFound': 'Plugin not found',
        'detail.notFoundLead': 'The link may be outdated, or the plugin has not been published yet.',
        'detail.noRelease': 'This plugin has no published release yet. The download button will appear automatically as soon as a release with a JAR is published.',
        'detail.openRelease': 'Open release on GitHub',
        'notFound.kicker': 'Error 404',
        'notFound.title': 'This page is missing',
        'notFound.lead': 'The link may be broken, or the page has moved. Head back to the catalog or open the installation guide.',
        'notFound.home': 'Back to plugins',
        'notFound.install': 'Installation guide',
        'req.loader': 'Avrix Loader',
        'req.api': 'Avrix API',
        'req.game': 'Project Zomboid',
        'req.java': 'JDK',
        'req.any': 'Any',
        'install.step1': 'Install Avrix Loader into the game or dedicated server root — not into <code class="path">plugins/</code>.',
        'install.step2': 'Put the plugin JAR into <code class="path">plugins/</code>. If the plugin requires Avrix API, put its JAR there too.',
        'install.step3': 'Start the game or server through the Avrix Loader.',
        'install.guide': 'Full installation guide',
        'install.kicker': 'Getting started',
        'install.title': 'Install Avrix in four steps',
        'install.lead': 'The loader is installed once. Plugins are JAR files in <code class="path">plugins/</code>, and Avrix API is optional — only some plugins need it.',
        'install.loaderTitle': 'Install Avrix Loader',
        'install.loaderText': 'Put the loader JAR into the game or dedicated server root, next to the executable. Do not put it into <code class="path">plugins/</code>.',
        'install.pluginsTitle': 'Add plugins',
        'install.pluginsText': 'Put plugin JARs into the <code class="path">plugins/</code> folder. Create it if it does not exist yet.',
        'install.apiTitle': 'Add Avrix API, if needed',
        'install.apiText': 'Avrix API is optional. Install it only when a plugin lists Avrix API in its requirements, and put its JAR into <code class="path">plugins/</code> next to the plugin.',
        'install.apiBadge': 'Optional',
        'install.startTitle': 'Start through the loader',
        'install.startText': 'Launch the game or dedicated server with Avrix Loader instead of the vanilla executable.',
        'install.structureTitle': 'Folder structure',
        'install.structureLead': 'ChatX is used as an example. The <code class="path">plugins/</code> folder can hold any number of plugin JARs.',
        'install.client': 'Client',
        'install.server': 'Dedicated server',
        'install.clientPath': 'steamapps/common/ProjectZomboid',
        'install.serverPath': 'steamapps/common/Project Zomboid Dedicated Server',
        'install.tip': 'The loader is updated independently of plugins: replace only the loader JAR when a new version is released.',
        'install.downloadLoader': 'Download loader',
        'install.downloadApi': 'Download API',
        'install.viewReleases': 'All releases',
        'footer.tagline': 'A catalog of plugins for Project Zomboid.',
        'footer.license': 'MIT License',
        'footer.data': 'Release data is loaded from GitHub.'
    },
    ru: {
        'meta.title': 'Avrix Plugins — каталог плагинов для Project Zomboid',
        'meta.installTitle': 'Установка Avrix — Avrix Plugins',
        'meta.notFoundTitle': 'Страница не найдена — Avrix Plugins',
        'skip': 'Перейти к каталогу',
        'nav.main': 'Основная навигация',
        'nav.catalog': 'Плагины',
        'nav.install': 'Установка',
        'nav.github': 'GitHub',
        'nav.lang': 'Язык',
        'hero.kicker': 'Каталог плагинов Avrix',
        'hero.title': 'Плагины, которые делают Project Zomboid <span class="accent">вашим</span>.',
        'hero.lead': 'Клиентские и серверные плагины для загрузчика Avrix. Описание возможностей и последний JAR прямо из GitHub Releases.',
        'hero.browse': 'Смотреть плагины',
        'hero.loader': 'Скачать Avrix Loader',
        'stats.plugins': 'Плагинов',
        'stats.releases': 'Релизов',
        'stats.downloads': 'Скачиваний',
        'catalog.kicker': 'Каталог',
        'catalog.title': 'Выберите плагин',
        'catalog.lead': 'Каждый плагин — это один JAR в папке <code class="path">plugins/</code>. Avrix Loader остаётся в корне игры или сервера, а Avrix API нужен не всем плагинам.',
        'catalog.search': 'Поиск по плагинам…',
        'filter.label': 'Фильтр плагинов',
        'filter.all': 'Все',
        'filter.client': 'Клиент',
        'filter.server': 'Сервер',
        'filter.both': 'Обе стороны',
        'filter.other': 'Другое',
        'filter.authorAll': 'Все авторы',
        'filter.releaseLabel': 'Статус релиза',
        'filter.releaseAll': 'Любой статус',
        'filter.released': 'Есть релиз',
        'filter.unreleased': 'Нет релиза',
        'filter.gameVersion': 'Версия игры',
        'filter.loaderVersion': 'Версия Loader',
        'filter.anyVersion': 'Любая версия',
        'filter.reset': 'Сбросить фильтры',
        'sort.label': 'Сортировка',
        'sort.newest': 'Сначала новые',
        'sort.name': 'По имени',
        'sort.downloads': 'По скачиваниям',
        'sort.releases': 'По релизам',
        'state.loading': 'Загружаем каталог…',
        'state.empty': 'Ничего не найдено. Попробуйте изменить фильтры.',
        'state.error': 'Не удалось получить релизы с GitHub. Кнопки скачивания появятся после следующего успешного запроса.',
        'state.fatal': 'Не удалось загрузить данные каталога. Проверьте соединение и попробуйте снова.',
        'state.fatalTitle': 'Каталог недоступен',
        'state.retry': 'Повторить',
        'card.latest': 'Версия',
        'card.updated': 'Обновлено',
        'card.download': 'Скачать',
        'card.details': 'Подробнее',
        'card.noRelease': 'Нет релиза',
        'card.preRelease': 'Пре-релиз',
        'badge.client': 'Клиент',
        'badge.server': 'Сервер',
        'badge.both': 'Обе стороны',
        'badge.other': 'Другое',
        'badge.new': 'Новинка',
        'badge.updated': 'Обновлён',
        'source.external': 'Внешний источник',
        'detail.back': 'Все плагины',
        'detail.about': 'О плагине',
        'detail.documentation': 'Документация',
        'detail.notes': 'Что нового',
        'detail.noNotes': 'В этом релизе нет описания.',
        'detail.releaseNotes': 'Описание приведено так, как оно написано в релизе на GitHub.',
        'detail.requirements': 'Совместимость',
        'detail.install': 'Установка',
        'detail.screenshots': 'Скриншоты',
        'detail.allReleases': 'Все релизы',
        'detail.source': 'Репозиторий',
        'detail.links': 'Ссылки',
        'feedback.title': 'Обратная связь',
        'feedback.report': 'Сообщить о баге',
        'feedback.request': 'Предложить функцию',
        'feedback.suggest': 'Предложить плагин',
        'lightbox.close': 'Закрыть',
        'lightbox.prev': 'Предыдущий скриншот',
        'lightbox.next': 'Следующий скриншот',
        'backToTop': 'Наверх',
        'detail.version': 'Версия',
        'detail.updated': 'Обновлено',
        'detail.downloads': 'Скачиваний',
        'detail.releases': 'Релизов',
        'detail.file': 'Файл',
        'detail.size': 'Размер',
        'detail.sha256': 'SHA-256',
        'detail.copySha': 'Скопировать SHA-256',
        'detail.copied': 'Скопировано',
        'detail.author': 'Автор',
        'detail.license': 'Лицензия',
        'detail.notFound': 'Плагин не найден',
        'detail.notFoundLead': 'Возможно, ссылка устарела или плагин ещё не опубликован.',
        'detail.noRelease': 'У этого плагина пока нет опубликованного релиза. Кнопка скачивания появится автоматически, как только выйдет релиз с JAR.',
        'detail.openRelease': 'Открыть релиз на GitHub',
        'notFound.kicker': 'Ошибка 404',
        'notFound.title': 'Такой страницы нет',
        'notFound.lead': 'Ссылка может быть устаревшей или страница переехала. Вернитесь в каталог или откройте гайд по установке.',
        'notFound.home': 'К каталогу плагинов',
        'notFound.install': 'Гайд по установке',
        'req.loader': 'Avrix Loader',
        'req.api': 'Avrix API',
        'req.game': 'Project Zomboid',
        'req.java': 'JDK',
        'req.any': 'Любая',
        'install.step1': 'Установите Avrix Loader в корень игры или выделенного сервера — не в <code class="path">plugins/</code>.',
        'install.step2': 'Положите JAR плагина в папку <code class="path">plugins/</code>. Если плагину нужен Avrix API, положите туда же и его JAR.',
        'install.step3': 'Запустите игру или сервер через загрузчик Avrix.',
        'install.guide': 'Подробный гайд по установке',
        'install.kicker': 'Начало работы',
        'install.title': 'Установка Avrix в четыре шага',
        'install.lead': 'Загрузчик ставится один раз. Плагины — это JAR-файлы в <code class="path">plugins/</code>, а Avrix API необязателен и нужен только некоторым плагинам.',
        'install.loaderTitle': 'Установите Avrix Loader',
        'install.loaderText': 'Положите JAR загрузчика в корень игры или выделенного сервера, рядом с исполняемым файлом. В <code class="path">plugins/</code> его класть нельзя.',
        'install.pluginsTitle': 'Добавьте плагины',
        'install.pluginsText': 'Положите JAR плагинов в папку <code class="path">plugins/</code>. Если её нет — создайте.',
        'install.apiTitle': 'Avrix API при необходимости',
        'install.apiText': 'Avrix API необязателен. Устанавливайте его, только если плагин указывает Avrix API в требованиях, и кладите JAR в <code class="path">plugins/</code> рядом с плагином.',
        'install.apiBadge': 'Необязательно',
        'install.startTitle': 'Запустите через загрузчик',
        'install.startText': 'Запускайте игру или выделенный сервер через Avrix Loader, а не через стандартный исполняемый файл.',
        'install.structureTitle': 'Структура папок',
        'install.structureLead': 'В примере используется ChatX. В папке <code class="path">plugins/</code> может лежать любое количество JAR-плагинов.',
        'install.client': 'Клиент',
        'install.server': 'Выделенный сервер',
        'install.clientPath': 'steamapps/common/ProjectZomboid',
        'install.serverPath': 'steamapps/common/Project Zomboid Dedicated Server',
        'install.tip': 'Загрузчик обновляется отдельно от плагинов: при выходе новой версии заменяйте только JAR загрузчика.',
        'install.downloadLoader': 'Скачать Loader',
        'install.downloadApi': 'Скачать API',
        'install.viewReleases': 'Все релизы',
        'footer.tagline': 'Каталог плагинов для Project Zomboid.',
        'footer.license': 'Лицензия MIT',
        'footer.data': 'Данные о релизах загружаются с GitHub.'
    }
};

let current = detectLang();
const listeners = new Set();

function detectLang() {
    try {
        const saved = localStorage.getItem(LANG_STORAGE_KEY);
        if (LOCALES.includes(saved)) return saved;
    } catch (error) {
        // Private mode can block storage; fall back to the browser language.
    }

    return (navigator.language || '').toLowerCase().startsWith('ru') ? 'ru' : 'en';
}

/**
 * Returns the active interface language.
 *
 * @returns {string} language code, "en" or "ru"
 */
export function lang() {
    return current;
}

/**
 * Returns the BCP-47 locale used for dates and numbers.
 *
 * @returns {string} locale identifier
 */
export function locale() {
    return current === 'ru' ? 'ru-RU' : 'en-US';
}

/**
 * Returns a translated interface string.
 *
 * @param {string} key dictionary key
 * @returns {string} translated string or the key itself
 */
export function t(key) {
    return DICT[current][key] ?? DICT.en[key] ?? key;
}

/**
 * Applies translations to the marked elements inside a root node.
 *
 * @param {ParentNode} root subtree to translate
 */
export function apply(root = document) {
    document.documentElement.lang = current;

    root.querySelectorAll('[data-i18n]').forEach((element) => {
        element.textContent = t(element.dataset.i18n);
    });
    root.querySelectorAll('[data-i18n-html]').forEach((element) => {
        element.innerHTML = t(element.dataset.i18nHtml);
    });
    root.querySelectorAll('[data-i18n-placeholder]').forEach((element) => {
        element.placeholder = t(element.dataset.i18nPlaceholder);
    });
    root.querySelectorAll('[data-i18n-aria-label]').forEach((element) => {
        element.setAttribute('aria-label', t(element.dataset.i18nAriaLabel));
    });
    document.querySelectorAll('[data-lang-btn]').forEach((button) => {
        const active = button.dataset.langBtn === current;
        button.classList.toggle('is-active', active);
        button.setAttribute('aria-pressed', String(active));
    });
}

/**
 * Registers a callback invoked after the language changes.
 *
 * @param {(next: string) => void} callback listener
 * @returns {() => void} unsubscribe function
 */
export function onChange(callback) {
    listeners.add(callback);
    return () => listeners.delete(callback);
}

/**
 * Switches the interface language and persists the choice.
 *
 * @param {string} next language code
 */
export function setLang(next) {
    if (!LOCALES.includes(next) || next === current) return;

    current = next;
    try {
        localStorage.setItem(LANG_STORAGE_KEY, next);
    } catch (error) {
        // The interface still switches; only persistence is unavailable.
    }
    apply();
    listeners.forEach((callback) => callback(next));
}

/**
 * Translates the initial markup and binds the language toggle buttons.
 */
export function init() {
    apply();
    document.querySelectorAll('[data-lang-btn]').forEach((button) => {
        button.addEventListener('click', () => setLang(button.dataset.langBtn));
    });
}
