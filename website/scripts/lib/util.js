/**
 * Small formatting and escaping helpers shared by the pages.
 */

const ESCAPES = {
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;'
};

/**
 * Escapes a value for safe insertion into HTML text or attributes.
 *
 * @param {unknown} value value to escape
 * @returns {string} escaped string
 */
export function esc(value) {
    return String(value ?? '').replace(/[&<>"']/g, (char) => ESCAPES[char]);
}

/**
 * Normalizes a plugin identifier for loose matching.
 *
 * @param {unknown} value identifier, tag prefix or module name
 * @returns {string} lowercase alphanumeric key
 */
export function norm(value) {
    return String(value ?? '').toLowerCase().replace(/[^a-z0-9]/g, '');
}

/**
 * Formats an ISO date for the active locale.
 *
 * @param {string} value ISO timestamp
 * @param {string} locale BCP-47 locale
 * @returns {string} localized date or an em dash when unavailable
 */
export function formatDate(value, locale) {
    if (!value) return '—';
    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return '—';

    return new Intl.DateTimeFormat(locale, {
        day: 'numeric',
        month: 'short',
        year: 'numeric'
    }).format(date);
}

/**
 * Extracts the first numeric version from a constraint such as ">=2.6.0".
 *
 * @param {string} value constraint or version text
 * @returns {string} version or an empty string
 */
export function extractVersion(value) {
    const match = /(\d+(?:\.\d+)*)/.exec(String(value ?? ''));
    return match ? match[1] : '';
}

/**
 * Compares two versions segment by segment.
 *
 * @param {string} left first version
 * @param {string} right second version
 * @returns {number} negative, zero or positive comparison result
 */
export function compareVersions(left, right) {
    const a = extractVersion(left).split('.').map((part) => Number.parseInt(part, 10) || 0);
    const b = extractVersion(right).split('.').map((part) => Number.parseInt(part, 10) || 0);
    const length = Math.max(a.length, b.length);

    for (let index = 0; index < length; index += 1) {
        const diff = (a[index] || 0) - (b[index] || 0);
        if (diff !== 0) return diff;
    }

    return 0;
}

/**
 * Checks whether a version satisfies a minimum requirement.
 *
 * @param {string} version selected version
 * @param {string} minimum required minimum version
 * @returns {boolean} true when the version is at least the minimum
 */
export function versionAtLeast(version, minimum) {
    return compareVersions(version, minimum) >= 0;
}

/**
 * Formats a counter using compact notation.
 *
 * @param {number} value counter value
 * @param {string} locale BCP-47 locale
 * @returns {string} localized compact number
 */
export function formatNumber(value, locale) {
    const number = Number(value) || 0;

    return new Intl.NumberFormat(locale, {
        notation: 'compact',
        maximumFractionDigits: 1
    }).format(number);
}

/**
 * Formats a download counter, keeping exact values below 10 000 and using
 * short suffixes above that ("12,3к", "1,2 млн", "10K").
 *
 * @param {number} value download count
 * @param {string} locale BCP-47 locale
 * @returns {string} formatted count
 */
export function formatDownloads(value, locale) {
    const number = Number(value) || 0;
    const absolute = Math.abs(number);
    const full = new Intl.NumberFormat(locale, { maximumFractionDigits: 0 });

    if (absolute < 10_000) return full.format(number);

    const russian = String(locale).toLowerCase().startsWith('ru');
    const units = [
        { divisor: 1_000_000_000, suffix: russian ? 'млрд' : 'B', spaced: russian },
        { divisor: 1_000_000, suffix: russian ? 'млн' : 'M', spaced: russian },
        { divisor: 1_000, suffix: russian ? 'к' : 'K', spaced: false }
    ];

    let index = units.findIndex((unit) => absolute >= unit.divisor);
    if (index === -1) return full.format(number);

    const formatUnit = (unit) => {
        const scaled = number / unit.divisor;
        const digits = Math.abs(scaled) >= 100 ? 0 : 1;
        const formatted = new Intl.NumberFormat(locale, {
            maximumFractionDigits: digits,
            minimumFractionDigits: 0
        }).format(scaled);
        const rounded = Number(scaled.toFixed(digits));

        return { formatted, rounded, unit };
    };

    let result = formatUnit(units[index]);

    if (Math.abs(result.rounded) >= 1000 && index > 0) {
        result = formatUnit(units[index - 1]);
    }

    const space = result.unit.spaced ? ' ' : '';
    return `${result.formatted}${space}${result.unit.suffix}`;
}

/**
 * Formats a byte count for the active locale.
 *
 * @param {number} value size in bytes
 * @param {string} locale BCP-47 locale
 * @returns {string} localized size such as "1.2 MB"
 */
export function formatBytes(value, locale) {
    const bytes = Number(value) || 0;
    if (bytes < 1024) return `${bytes} B`;

    const units = ['KB', 'MB', 'GB'];
    let size = bytes;
    let index = -1;

    do {
        size /= 1024;
        index += 1;
    } while (size >= 1024 && index < units.length - 1);

    const formatted = new Intl.NumberFormat(locale, { maximumFractionDigits: 1 }).format(size);
    return `${formatted} ${units[index]}`;
}

/**
 * Returns a short "owner/name" repository label.
 *
 * @param {{owner: string, name: string}|null} repo repository
 * @returns {string} label or an empty string
 */
export function repoLabel(repo) {
    return repo ? `${repo.owner}/${repo.name}` : '';
}

/**
 * Checks whether two repositories refer to the same GitHub repository.
 *
 * @param {{owner: string, name: string}|null} left first repository
 * @param {{owner: string, name: string}|null} right second repository
 * @returns {boolean} true when both identify the same repository
 */
export function sameRepo(left, right) {
    if (!left || !right) return false;

    return left.owner.toLowerCase() === right.owner.toLowerCase()
        && left.name.toLowerCase() === right.name.toLowerCase();
}

/**
 * Formats a date relative to now (for example "yesterday" or "2 weeks ago").
 *
 * Falls back to an absolute date for values older than about a month.
 *
 * @param {string} value ISO timestamp
 * @param {string} locale BCP-47 locale
 * @returns {string} localized relative date or an em dash when unavailable
 */
export function formatRelativeDate(value, locale) {
    if (!value) return '—';

    const date = new Date(value);
    if (Number.isNaN(date.getTime())) return '—';

    const diff = date.getTime() - Date.now();
    const absolute = Math.abs(diff);
    const relative = new Intl.RelativeTimeFormat(locale, { numeric: 'auto' });

    if (absolute < 60_000) return relative.format(0, 'second');
    if (absolute < 3_600_000) return relative.format(Math.round(diff / 60_000), 'minute');
    if (absolute < 86_400_000) return relative.format(Math.round(diff / 3_600_000), 'hour');
    if (absolute < 604_800_000) return relative.format(Math.round(diff / 86_400_000), 'day');
    if (absolute < 2_592_000_000) return relative.format(Math.round(diff / 604_800_000), 'week');

    return formatDate(value, locale);
}

/**
 * Turns a release identifier into a human-readable plugin name.
 *
 * @param {string} value identifier such as "my-plugin"
 * @returns {string} title-cased name
 */
export function titleize(value) {
    return String(value ?? '')
        .replace(/[-_.]+/g, ' ')
        .replace(/\s+/g, ' ')
        .trim()
        .replace(/\b\w/g, (char) => char.toUpperCase());
}

const AUTO_COLORS = ['#ff6b57', '#5ee6a8', '#ffc266', '#a89bff', '#7dd3fc', '#f472b6'];

/**
 * Picks a stable accent color for a plugin identifier.
 *
 * @param {string} value plugin identifier
 * @returns {string} hex color
 */
export function colorForKey(value) {
    let hash = 0;
    const text = String(value ?? '');

    for (let index = 0; index < text.length; index += 1) {
        hash = (hash * 31 + text.charCodeAt(index)) >>> 0;
    }

    return AUTO_COLORS[hash % AUTO_COLORS.length];
}

/**
 * Formats the author list for compact display.
 *
 * A single author is shown as-is, multiple authors become the first name
 * followed by the number of remaining authors (for example "Brov3r +2").
 *
 * @param {Array<string>} authors author names
 * @returns {string} compact author label or an empty string
 */
export function formatAuthors(authors) {
    if (!Array.isArray(authors) || authors.length === 0) return '';
    if (authors.length === 1) return authors[0];
    return `${authors[0]} +${authors.length - 1}`;
}
