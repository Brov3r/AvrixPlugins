/**
 * Flag assets from the flag-icons package.
 *
 * Only the flags used by the configured locales are bundled. The locale
 * manifest selects a flag by ISO 3166-1 alpha-2 code. Explicit external URLs
 * keep lazily loaded flag images out of each page's HTML.
 */
import br from 'flag-icons/flags/4x3/br.svg?url&no-inline';
import cn from 'flag-icons/flags/4x3/cn.svg?url&no-inline';
import de from 'flag-icons/flags/4x3/de.svg?url&no-inline';
import es from 'flag-icons/flags/4x3/es.svg?url&no-inline';
import fr from 'flag-icons/flags/4x3/fr.svg?url&no-inline';
import gb from 'flag-icons/flags/4x3/gb.svg?url&no-inline';
import jp from 'flag-icons/flags/4x3/jp.svg?url&no-inline';
import kr from 'flag-icons/flags/4x3/kr.svg?url&no-inline';
import pl from 'flag-icons/flags/4x3/pl.svg?url&no-inline';
import ru from 'flag-icons/flags/4x3/ru.svg?url&no-inline';

export const FLAGS: Record<string, string> = {
    br,
    cn,
    de,
    es,
    fr,
    gb,
    jp,
    kr,
    pl,
    ru
};

/**
 * Resolves the bundled flag image for a country code.
 *
 * @param code ISO 3166-1 alpha-2 country code from the locale manifest
 * @returns asset URL or undefined when the flag is not bundled
 */
export function flagUrl(code: string): string | undefined {
    return FLAGS[code.toLowerCase()];
}
