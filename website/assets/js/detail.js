/**
 * Plugin detail page: renders repository metadata, README sections and the
 * latest GitHub release.
 */

import * as i18n from './i18n.js';
import './back-to-top.js';
import { loadLiveCatalog } from './catalog-model.js';
import { accentOf, downloadButton, freshnessBadge, labelWithIcon, preBadge, sideBadge } from './components.js';
import { versionOf } from './github.js';
import { icon } from './icons.js';
import { initLightbox } from './lightbox.js';
import { renderMarkdown } from './markdown.js';
import { applyPluginInfo, fetchPluginInfo } from './plugin-info.js';
import { loadSnapshot } from './snapshot.js';
import { setJsonLd, updateSeo } from './seo.js';
import { loadSources } from './sources.js';
import { esc, formatAuthors, formatBytes, formatDate, formatDownloads, formatNumber, formatRelativeDate, norm, repoLabel, sameRepo } from './util.js';
import {
    API_RELEASES_URL,
    JAVA_DOWNLOAD_URL,
    LOADER_RELEASES_URL,
    STEAM_URL,
    licenseUrl,
    rawUrl,
    repoUrl,
    resolveRepo,
    sourceUrl
} from './config.js';

const requested = new URLSearchParams(window.location.search).get('id') || '';

const state = {
    repo: null,
    item: null,
    info: null,
    templates: {},
    checksum: '',
    failed: false,
    fatal: false
};

const dom = {
    loading: document.getElementById('detail-loading'),
    content: document.getElementById('detail-content'),
    message: document.getElementById('detail-message'),
    messageTitle: document.getElementById('detail-message-title'),
    messageLead: document.getElementById('detail-message-lead'),
    banner: document.getElementById('detail-banner'),
    hero: document.getElementById('detail-hero'),
    glyph: document.getElementById('detail-glyph'),
    name: document.getElementById('detail-name'),
    badges: document.getElementById('detail-badges'),
    tagline: document.getElementById('detail-tagline'),
    sourceRepo: document.getElementById('detail-source-repo'),
    sourceRepoName: document.getElementById('detail-source-repo-name'),
    actions: document.getElementById('detail-actions'),
    stats: document.getElementById('detail-stats'),
    about: document.getElementById('detail-about'),
    description: document.getElementById('detail-description'),
    readmeSection: document.getElementById('detail-readme-section'),
    readme: document.getElementById('detail-readme'),    notesSection: document.getElementById('detail-notes-section'),
    notes: document.getElementById('detail-notes'),
    shotsSection: document.getElementById('detail-shots-section'),
    shots: document.getElementById('detail-shots'),
    noRelease: document.getElementById('detail-no-release'),
    requirementsSection: document.getElementById('detail-requirements-section'),
    requirements: document.getElementById('detail-requirements'),
    links: document.getElementById('detail-links'),
    file: document.getElementById('detail-file'),
    fileName: document.getElementById('detail-file-name'),
    fileSize: document.getElementById('detail-file-size'),
    shaCopy: document.getElementById('detail-sha-copy'),
    sha: document.getElementById('detail-sha'),
    shaCopied: document.getElementById('detail-sha-copied')
};

init();

async function init() {
    i18n.init();
    initLightbox();
    dom.shaCopy.addEventListener('click', copyChecksum);
    i18n.onChange(render);

    try {
        const snapshot = await loadSnapshot();
        state.repo = snapshot?.repo || resolveRepo();
        state.templates = snapshot?.feedbackTemplates || {};

        state.item = findItem(snapshot?.items || []);

        if (!state.item) {
            const sources = await loadSources();
            const live = await loadLiveCatalog(sources, { force: Boolean(snapshot) });
            state.item = findItem(live.items);

            if (!state.item && live.errors.length) {
                console.error('Failed to load some catalog sources', live.errors);
                state.failed = true;
            }
        }

        applyRepoLinks();

        if (state.item) {
            const plugin = state.item.plugin;
            state.info = plugin.info || await fetchPluginInfo(pluginRepo(plugin), plugin);
            applyPluginInfo(plugin, state.info);
        }
    } catch (error) {
        console.error('Failed to load the plugin catalog', error);
        state.fatal = true;
    }

    render();
}

function pluginRepo(plugin) {
    return plugin?.repo || state.repo;
}

function applyRepoLinks() {
    document.querySelectorAll('[data-repo-link]').forEach((link) => {
        link.href = repoUrl(state.repo);
    });
    document.querySelectorAll('[data-license-link]').forEach((link) => {
        link.href = licenseUrl(state.repo);
    });
}

function findItem(items) {
    if (!requested) return null;

    const wanted = norm(requested);

    return items.find((item) => norm(item.id) === wanted)
        || items.find((item) => norm(item.plugin.name) === wanted)
        || items.find((item) => norm(String(item.plugin.source || '').split('/').pop()) === wanted)
        || null;
}

/**
 * Re-renders every dynamic fragment for the active language.
 */
function render() {
    if (state.fatal) {
        renderMessage(i18n.t('state.fatalTitle'), i18n.t('state.fatal'));
        return;
    }

    if (!state.item) {
        renderMessage(i18n.t('detail.notFound'), i18n.t('detail.notFoundLead'));
        return;
    }

    const item = state.item;
    const plugin = item.plugin;

    dom.loading.hidden = true;
    dom.message.hidden = true;
    dom.content.hidden = false;
    dom.banner.hidden = !state.failed;

    const accent = accentOf(plugin);
    dom.hero.style.setProperty('--accent', accent);
    dom.glyph.textContent = plugin.glyph || String(plugin.name || '?').charAt(0).toUpperCase();
    dom.glyph.style.setProperty('--accent', accent);
    dom.name.textContent = plugin.name;
    dom.tagline.textContent = taglineOf(plugin);
    dom.badges.innerHTML = sideBadge(plugin) + freshnessBadge(item) + preBadge(item);

    const pluginRepository = pluginRepo(plugin);
    const externalSource = !sameRepo(pluginRepository, state.repo);
    dom.sourceRepo.hidden = !externalSource;
    if (externalSource) {
        dom.sourceRepo.href = repoUrl(pluginRepository);
        dom.sourceRepoName.textContent = repoLabel(pluginRepository);
        dom.sourceRepo.title = i18n.t('source.external');
    }

    document.title = `${plugin.name} — Avrix Plugins`;
    document.querySelector('meta[name="description"]')?.setAttribute('content', taglineOf(plugin));

    const pageUrl = `${window.location.origin}${window.location.pathname}?id=${encodeURIComponent(item.id)}`;
    const image = plugin.images?.length
        ? rawUrl(pluginRepo(plugin), plugin.images[0])
        : new URL('assets/img/favicon.svg', window.location.href).href;
    updateSeo({
        title: `${plugin.name} — Avrix Plugins`,
        description: taglineOf(plugin),
        image,
        url: pageUrl
    });
    setJsonLd('plugin-jsonld', softwareApplication(item, plugin, pageUrl, image));

    renderActions(item);
    renderStats(item);
    renderFile(item);
    renderAbout(plugin);
    renderReadmeSections(plugin);
    renderNotes(item);
    renderShots(plugin);
    renderRequirements();
    renderLinks(item);
}

function renderFile(item) {
    const jar = item.jar;
    dom.file.hidden = !jar;

    if (!jar) {
        state.checksum = '';
        return;
    }

    dom.fileName.innerHTML = `${esc(jar.name)}${icon('download', 'file-name__icon')}`;
    dom.fileName.href = jar.url;
    dom.fileName.title = jar.name;
    dom.fileName.setAttribute('download', '');
    dom.fileSize.textContent = formatBytes(jar.size, i18n.locale());

    const checksum = jar.sha256 || '';
    state.checksum = checksum;
    dom.shaCopy.hidden = !checksum;
    dom.sha.textContent = checksum;
    dom.shaCopy.title = checksum;
    dom.shaCopied.hidden = true;
}

let copyTimer = 0;

async function copyChecksum() {
    if (!state.checksum) return;

    try {
        await navigator.clipboard.writeText(state.checksum);
        dom.shaCopied.hidden = false;
        window.clearTimeout(copyTimer);
        copyTimer = window.setTimeout(() => {
            dom.shaCopied.hidden = true;
        }, 1600);
    } catch (error) {
        console.warn('Could not copy the SHA-256 checksum', error);
    }
}

function taglineOf(plugin) {
    return state.info?.metadata?.description
        || plugin.tagline
        || plugin.description
        || state.info?.intro
        || '';
}

function softwareApplication(item, plugin, url, image) {
    const metadata = plugin.metadata || {};
    const authors = Array.isArray(metadata.authors) ? metadata.authors : [];
    const version = item.latest ? versionOf(item.latest) : '';
    const data = {
        '@context': 'https://schema.org',
        '@type': 'SoftwareApplication',
        name: plugin.name,
        applicationCategory: 'GameApplication',
        operatingSystem: 'Windows',
        description: taglineOf(plugin),
        url,
        image,
        offers: {
            '@type': 'Offer',
            price: '0',
            priceCurrency: 'USD'
        }
    };

    if (version) data.softwareVersion = version;
    if (item.jar) data.downloadUrl = item.jar.url;
    if (metadata.license) data.license = `${repoUrl(pluginRepo(plugin))}/blob/main/LICENSE`;
    if (authors.length) {
        data.author = authors.map((name) => ({ '@type': 'Person', name }));
    }
    if (plugin.source) {
        data.codeRepository = sourceUrl(pluginRepo(plugin), plugin.source);
    } else {
        data.codeRepository = repoUrl(pluginRepo(plugin));
    }

    return data;
}

function renderMessage(title, lead) {
    dom.loading.hidden = true;
    dom.content.hidden = true;
    dom.message.hidden = false;
    dom.messageTitle.textContent = title;
    dom.messageLead.textContent = lead;
    document.title = `${title} — Avrix Plugins`;
}

function releaseQuery(item) {
    const tag = item.latest?.tag || '';
    const parts = tag.split('/').filter(Boolean);

    if (parts.length >= 2) {
        return parts[parts.length - 2];
    }

    return '';
}

function releasesUrlFor(item) {
    const base = `${repoUrl(pluginRepo(item.plugin))}/releases`;
    const query = releaseQuery(item);
    return query ? `${base}?q=${encodeURIComponent(query)}` : base;
}

function clientInfo() {
    const data = navigator.userAgentData;
    if (data) {
        const platform = data.platform || 'Unknown OS';
        const brand = (data.brands || []).find((entry) => entry.brand && !/not.?a.?brand/i.test(entry.brand));
        return brand ? `${platform} · ${brand.brand} ${brand.version}` : platform;
    }

    return navigator.userAgent;
}

function osInfo() {
    return navigator.userAgentData?.platform || navigator.platform || 'Unknown';
}

function feedbackContext(item) {
    const version = item.latest ? `v${versionOf(item.latest)}` : 'no release';
    const lines = [
        `**🔌 Plugin:** ${item.plugin.name} (${version})`,
        `**🔗 Page:** ${window.location.href}`,
        `**🖥️ Client:** ${clientInfo()}`
    ];

    if (item.jar?.sha256) {
        lines.push(`**🧩 SHA-256:** ${item.jar.sha256}`);
    }

    return lines;
}

function stripFrontmatter(template) {
    return String(template ?? '').replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n?/, '').trim();
}

function fillTemplate(template, item, kind) {
    const dependencies = item.plugin.metadata?.dependencies || {};
    const side = item.plugin.side === 'client'
        ? 'Client'
        : item.plugin.side === 'server'
            ? 'Server'
            : 'Both';

    let body = stripFrontmatter(template);

    body = body
        .replace(/^- OS:\s*$/m, () => `- OS: ${osInfo()}`)
        .replace(
            /^- Avrix Version:\s*$/m,
            () => `- Avrix Version: ${dependencies['avrix-loader'] || 'not specified'} (required)`
        )
        .replace(
            /^- Project Zomboid Version:\s*$/m,
            () => `- Project Zomboid Version: ${dependencies['project-zomboid'] || 'not specified'} (required)`
        )
        .replace(/^- Affects:.*$/m, () => `- Affects: \`${side}\``);

    return `${feedbackContext(item).join('\n')}\n\n${body}`;
}

function feedbackBody(item, kind, useTemplate) {
    const template = useTemplate ? state.templates?.[kind] : '';
    if (template) return fillTemplate(template, item, kind);

    const dependencies = item.plugin.metadata?.dependencies || {};
    const lines = [
        ...feedbackContext(item),
        `**Avrix Loader:** ${dependencies['avrix-loader'] || 'not specified'}`,
        `**Avrix API:** ${dependencies['avrix-api'] || 'not specified'}`,
        `**Project Zomboid:** ${dependencies['project-zomboid'] || 'not specified'}`,
        '',
        kind === 'bug' ? '**What happened?**' : '**What would you like to see?**',
        ''
    ];

    return lines.join('\n');
}

function feedbackUrl(item, template, kind) {
    const repo = pluginRepo(item.plugin);
    const isMainRepo = repo.owner.toLowerCase() === 'brov3r' && repo.name.toLowerCase() === 'avrixplugins';
    const params = new URLSearchParams({
        title: `[${item.plugin.name}] `,
        body: feedbackBody(item, kind, isMainRepo)
    });

    if (isMainRepo) {
        params.set('template', template);
    }

    return `${repoUrl(repo)}/issues/new?${params.toString()}`;
}

function renderActions(item) {
    const actions = [downloadButton(item)];
    const releasesUrl = releasesUrlFor(item);
    const repo = pluginRepo(item.plugin);
    const repositoryUrl = item.plugin.source ? sourceUrl(repo, item.plugin.source) : repoUrl(repo);

    actions.push(`<a class="btn btn--ghost" href="${esc(repositoryUrl)}" target="_blank" rel="noopener">${esc(i18n.t('detail.source'))}${icon('external', 'btn-icon')}</a>`);

    if (item.latest) {
        actions.push(`<a class="btn btn--ghost" href="${esc(releasesUrl)}" target="_blank" rel="noopener">${esc(i18n.t('detail.allReleases'))}${icon('external', 'btn-icon')}</a>`);
    }

    actions.push(`<a class="btn btn--ghost" href="${esc(feedbackUrl(item, 'bug_report.md', 'bug'))}" target="_blank" rel="noopener">${icon('bug', 'btn-icon')}<span>${esc(i18n.t('feedback.report'))}</span></a>`);
    actions.push(`<a class="btn btn--ghost" href="${esc(feedbackUrl(item, 'feature_request.md', 'feature'))}" target="_blank" rel="noopener">${icon('feature', 'btn-icon')}<span>${esc(i18n.t('feedback.request'))}</span></a>`);

    dom.actions.innerHTML = actions.join('');
}

function renderStats(item) {
    const rows = [];
    const metadata = state.info?.metadata || {};
    const authors = Array.isArray(metadata.authors) ? metadata.authors : [];
    const license = metadata.license || '';

    if (item.latest) {
        const version = versionOf(item.latest);
        rows.push([labelWithIcon('tag', i18n.t('detail.version')), version ? `v${version}` : item.latest.tag]);
        rows.push([
            labelWithIcon('calendar', i18n.t('detail.updated')),
            formatRelativeDate(item.latest.publishedAt, i18n.locale()),
            formatDate(item.latest.publishedAt, i18n.locale())
        ]);
    } else {
        rows.push([labelWithIcon('tag', i18n.t('detail.version')), '—']);
        rows.push([labelWithIcon('calendar', i18n.t('detail.updated')), '—']);
    }

    if (authors.length) {
        rows.push([labelWithIcon('user', i18n.t('detail.author')), formatAuthors(authors), authors.join(', ')]);
    }
    if (license) rows.push([labelWithIcon('license', i18n.t('detail.license')), license]);
    if (item.latest) {
        rows.push([
            labelWithIcon('download', i18n.t('detail.downloads')),
            formatDownloads(item.totalDownloads, i18n.locale()),
            String(item.totalDownloads)
        ]);
        rows.push([labelWithIcon('releases', i18n.t('detail.releases')), String(item.releases.length)]);
    }

    dom.stats.innerHTML = rows
        .map(([label, value, title]) => `<div><dt>${label}</dt><dd${title ? ` title="${esc(title)}"` : ''}>${esc(value)}</dd></div>`)
        .join('');
}

function renderAbout(plugin) {
    const text = state.info?.intro || state.info?.metadata?.description || plugin.description || '';

    dom.about.hidden = !text;
    dom.description.innerHTML = text ? `<p>${esc(text)}</p>` : '';
}

function markdownLinks(plugin) {
    const repo = pluginRepo(plugin);
    const root = `https://github.com/${repo.owner}/${repo.name}/blob/main/`;
    const base = plugin.source ? `${plugin.source}/` : '';

    return (url) => {
        if (/^(https?:|mailto:)/i.test(url) || url.startsWith('#')) return url;
        if (/^[a-z][a-z0-9+.-]*:/i.test(url)) return '';

        const relative = url.startsWith('/')
            ? url.slice(1)
            : `${base}${url.replace(/^\.\//, '')}`;

        try {
            return new URL(relative, root).href;
        } catch (error) {
            return '';
        }
    };
}

function renderReadmeSections(plugin) {
    const sections = state.info?.sections || [];
    const resolveLink = markdownLinks(plugin);

    dom.readmeSection.hidden = sections.length === 0;
    dom.readme.innerHTML = sections.map((section) => `
        <article class="readme-section">
            <h3>${esc(section.title)}</h3>
            <div class="prose">${renderMarkdown(section.markdown, { resolveLink })}</div>
        </article>`).join('');
}

function renderNotes(item) {
    if (!item.latest) {
        dom.notesSection.hidden = true;
        dom.noRelease.hidden = false;
        return;
    }

    dom.notesSection.hidden = false;
    dom.noRelease.hidden = true;

    const body = renderMarkdown(item.latest.body, { resolveLink: markdownLinks(item.plugin) });

    dom.notes.innerHTML = `
        <div class="release-meta">
            <a href="${esc(item.latest.htmlUrl)}" target="_blank" rel="noopener">${esc(item.latest.tag)}</a>
            <span>${esc(formatDate(item.latest.publishedAt, i18n.locale()))}</span>
        </div>
        <div class="prose">
            ${body || `<p class="muted">${esc(i18n.t('detail.noNotes'))}</p>`}
        </div>
        ${body ? `<p class="prose-caption">${esc(i18n.t('detail.releaseNotes'))}</p>` : ''}
    `;
}

function renderShots(plugin) {
    const images = Array.isArray(plugin.images) ? plugin.images : [];
    dom.shotsSection.hidden = images.length === 0;

    dom.shots.innerHTML = images.map((path) => {
        const url = rawUrl(pluginRepo(plugin), path);
        return `<button class="shot" type="button" data-lightbox="${esc(url)}" data-lightbox-alt="${esc(plugin.name)} screenshot">
            <img src="${esc(url)}" alt="${esc(plugin.name)} screenshot" loading="lazy" decoding="async">
        </button>`;
    }).join('');
}

const REQUIREMENT_LINKS = {
    'avrix-loader': { label: 'req.loader', href: LOADER_RELEASES_URL },
    'avrix-api': { label: 'req.api', href: API_RELEASES_URL },
    'project-zomboid': { label: 'req.game', href: STEAM_URL }
};

function formatConstraint(value) {
    const text = String(value ?? '').trim();
    if (!text || text === '*') return i18n.t('req.any');

    const atLeast = /^>=\s*(.+)$/.exec(text);
    return atLeast ? `${atLeast[1]}+` : text;
}

function renderRequirements() {
    const dependencies = state.info?.metadata?.dependencies || {};
    const rows = [];

    for (const [id, link] of Object.entries(REQUIREMENT_LINKS)) {
        const constraint = dependencies[id];
        if (!constraint) continue;

        rows.push({
            label: i18n.t(link.label),
            value: formatConstraint(constraint),
            href: link.href
        });
    }

    rows.push({ label: i18n.t('req.java'), value: '25+', href: JAVA_DOWNLOAD_URL });

    dom.requirements.innerHTML = rows.map((row) => `
        <div>
            <dt>${row.href
                ? `<a href="${esc(row.href)}" target="_blank" rel="noopener">${esc(row.label)}<span aria-hidden="true">↗</span></a>`
                : esc(row.label)}</dt>
            <dd>${esc(row.value)}</dd>
        </div>`).join('');
}

function renderLinks(item) {
    const links = [];

    if (item.plugin.source) {
        links.push([i18n.t('detail.source'), sourceUrl(pluginRepo(item.plugin), item.plugin.source)]);
    } else {
        links.push([i18n.t('detail.source'), repoUrl(pluginRepo(item.plugin))]);
    }
    if (item.latest) {
        links.push([i18n.t('detail.openRelease'), item.latest.htmlUrl]);
        links.push([i18n.t('detail.allReleases'), releasesUrlFor(item)]);
    }
    links.push([i18n.t('req.loader'), LOADER_RELEASES_URL]);
    links.push([i18n.t('req.api'), API_RELEASES_URL]);

    dom.links.innerHTML = links
        .map(([label, href]) => `<li><a href="${esc(href)}" target="_blank" rel="noopener">${esc(label)}<span aria-hidden="true">↗</span></a></li>`)
        .join('');
}
