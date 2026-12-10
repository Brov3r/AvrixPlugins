/**
 * Flag assets from the flag-icons package.
 *
 * Only the flags used by the configured locales are bundled. The locale
 * manifest selects a flag by ISO 3166-1 alpha-2 code.
 */
import br from 'flag-icons/flags/4x3/br.svg?url';
import cn from 'flag-icons/flags/4x3/cn.svg?url';
import de from 'flag-icons/flags/4x3/de.svg?url';
import es from 'flag-icons/flags/4x3/es.svg?url';
import fr from 'flag-icons/flags/4x3/fr.svg?url';
import gb from 'flag-icons/flags/4x3/gb.svg?url';
import jp from 'flag-icons/flags/4x3/jp.svg?url';
import kr from 'flag-icons/flags/4x3/kr.svg?url';
import pl from 'flag-icons/flags/4x3/pl.svg?url';
import ru from 'flag-icons/flags/4x3/ru.svg?url';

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
