/**
 * Small SEO helpers for dynamic pages.
 */

function meta(attribute, name, content) {
    let element = document.head.querySelector(`meta[${attribute}="${name}"]`);
    if (!element) {
        element = document.createElement('meta');
        element.setAttribute(attribute, name);
        document.head.append(element);
    }
    element.setAttribute('content', content || '');
}

/**
 * Updates the document description, Open Graph, Twitter and canonical tags.
 *
 * @param {{title?: string, description?: string, image?: string, url?: string}} data page metadata
 */
export function updateSeo({ title, description, image, url } = {}) {
    const canonicalUrl = url || window.location.href;
    const imageUrl = image || new URL('assets/img/favicon.svg', window.location.href).href;

    if (title) document.title = title;

    meta('name', 'description', description);
    meta('property', 'og:title', title || document.title);
    meta('property', 'og:description', description);
    meta('property', 'og:type', 'website');
    meta('property', 'og:site_name', 'Avrix Plugins');
    meta('property', 'og:url', canonicalUrl);
    meta('property', 'og:image', imageUrl);
    meta('name', 'twitter:card', 'summary_large_image');
    meta('name', 'twitter:title', title || document.title);
    meta('name', 'twitter:description', description);
    meta('name', 'twitter:image', imageUrl);

    let canonical = document.head.querySelector('link[rel="canonical"]');
    if (!canonical) {
        canonical = document.createElement('link');
        canonical.rel = 'canonical';
        document.head.append(canonical);
    }
    canonical.href = canonicalUrl;
}

/**
 * Adds or replaces a JSON-LD block.
 *
 * @param {string} id script element id
 * @param {object} data structured data
 */
export function setJsonLd(id, data) {
    let script = document.getElementById(id);
    if (!script) {
        script = document.createElement('script');
        script.type = 'application/ld+json';
        script.id = id;
        document.head.append(script);
    }
    script.textContent = JSON.stringify(data);
}
