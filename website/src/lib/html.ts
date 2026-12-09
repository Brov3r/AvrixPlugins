const ESCAPES: Record<string, string> = {
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;'
};

/**
 * Escapes a value for safe insertion into HTML text or attributes.
 *
 * @param value value to escape
 * @returns escaped string
 */
export function esc(value: unknown): string {
    return String(value ?? '').replace(/[&<>"']/g, (character) => ESCAPES[character]);
}

/**
 * Removes HTML tags from a string.
 *
 * @param value markup or plain text
 * @returns text without tags
 */
export function stripTags(value: string): string {
    return String(value ?? '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim();
}

/**
 * Escapes text and converts backtick-delimited fragments into inline code.
 *
 * @param value translated text with optional `code` fragments
 * @returns safe HTML
 */
export function inlineCode(value: string): string {
    return esc(value).replace(/`([^`]+)`/g, '<code class="inline-code">$1</code>');
}

/**
 * Renders trusted translated text with inline code and optional brand
 * highlighting.
 *
 * @param value translated text
 * @param options rendering options
 * @returns safe HTML
 */
export function richText(value: string, { highlightBrands = false } = {}): string {
    let html = inlineCode(value);

    if (highlightBrands) {
        html = html
            .replace(/Project Zomboid/g, '<span class="text-gradient">Project Zomboid</span>')
            .replace(/\bAvrix\b/g, '<span class="text-gradient">Avrix</span>');
    }

    return html;
}

/**
 * Escapes a value for an XML document.
 *
 * @param value value to escape
 * @returns escaped string
 */
export function escapeXml(value: string): string {
    return String(value ?? '').replace(/[<>&'"]/g, (character) => ({
        '<': '&lt;',
        '>': '&gt;',
        '&': '&amp;',
        "'": '&apos;',
        '"': '&quot;'
    }[character] ?? character));
}
