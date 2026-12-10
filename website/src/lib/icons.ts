/**
 * Icon registry backed by Lucide and Simple Icons.
 *
 * Only the icons used by the site are imported, so the client bundle stays
 * small while the SVG data itself is maintained by the icon libraries.
 */
import {
    AlertTriangle,
    ArrowLeft,
    ArrowRight,
    ArrowUp,
    ArrowUpDown,
    ArrowUpRight,
    BadgeCheck,
    BookOpen,
    Bug,
    Calendar,
    Check,
    ChevronDown,
    ChevronRight,
    CircleCheck,
    CircleHelp,
    Clock,
    Code,
    Coffee,
    Copy,
    Cpu,
    Disc,
    Download,
    ExternalLink,
    FileArchive,
    Fingerprint,
    Flame,
    Folder,
    Funnel,
    Gamepad,
    Globe,
    HardDrive,
    Image,
    Info,
    Layers,
    LayoutGrid,
    Lightbulb,
    Link,
    ListChecks,
    ListOrdered,
    Menu,
    MessageSquare,
    Monitor,
    Newspaper,
    Package,
    Play,
    Power,
    Puzzle,
    RefreshCw,
    Rocket,
    RotateCcw,
    Rows3,
    Scale,
    Search,
    Server,
    Share2,
    Shield,
    ShieldCheck,
    Sparkles,
    Star,
    Tag,
    Terminal,
    User,
    Video,
    Wrench,
    X,
    Zap,
    type IconNode
} from 'lucide';
import { siDiscord, siGithub, siReddit, siSteam, siTelegram, siX } from 'simple-icons';

import { esc } from './html';

interface StrokeIcon {
    kind: 'stroke';
    node: IconNode;
}

interface FilledIcon {
    kind: 'filled';
    path: string;
}

export type IconDefinition = StrokeIcon | FilledIcon;

const stroke = (node: IconNode): StrokeIcon => ({ kind: 'stroke', node });
const filled = (path: string): FilledIcon => ({ kind: 'filled', path });

export const ICONS: Record<string, IconDefinition> = {
    steam: filled(siSteam.path),
    discord: filled(siDiscord.path),
    github: filled(siGithub.path),
    reddit: filled(siReddit.path),
    telegram: filled(siTelegram.path),
    'x-twitter': filled(siX.path),
    'share-2': stroke(Share2),
    download: stroke(Download),
    'layout-grid': stroke(LayoutGrid),
    'rows-3': stroke(Rows3),
    'arrow-right': stroke(ArrowRight),
    'arrow-left': stroke(ArrowLeft),
    'arrow-up-down': stroke(ArrowUpDown),
    'arrow-up-right': stroke(ArrowUpRight),
    'external-link': stroke(ExternalLink),
    search: stroke(Search),
    filter: stroke(Funnel),
    'chevron-down': stroke(ChevronDown),
    'chevron-right': stroke(ChevronRight),
    tag: stroke(Tag),
    calendar: stroke(Calendar),
    user: stroke(User),
    'badge-check': stroke(BadgeCheck),
    'hard-drive': stroke(HardDrive),
    fingerprint: stroke(Fingerprint),
    copy: stroke(Copy),
    check: stroke(Check),
    info: stroke(Info),
    'book-open': stroke(BookOpen),
    image: stroke(Image),
    video: stroke(Video),
    newspaper: stroke(Newspaper),
    'shield-check': stroke(ShieldCheck),
    wrench: stroke(Wrench),
    link: stroke(Link),
    bug: stroke(Bug),
    lightbulb: stroke(Lightbulb),
    monitor: stroke(Monitor),
    server: stroke(Server),
    layers: stroke(Layers),
    package: stroke(Package),
    'circle-help': stroke(CircleHelp),
    sparkles: stroke(Sparkles),
    zap: stroke(Zap),
    folder: stroke(Folder),
    gamepad: stroke(Gamepad),
    coffee: stroke(Coffee),
    'alert-triangle': stroke(AlertTriangle),
    x: stroke(X),
    menu: stroke(Menu),
    globe: stroke(Globe),
    'arrow-up': stroke(ArrowUp),
    shield: stroke(Shield),
    cpu: stroke(Cpu),
    terminal: stroke(Terminal),
    disc: stroke(Disc),
    scale: stroke(Scale),
    'message-square': stroke(MessageSquare),
    'file-archive': stroke(FileArchive),
    code: stroke(Code),
    rocket: stroke(Rocket),
    'list-checks': stroke(ListChecks),
    'list-ordered': stroke(ListOrdered),
    'circle-check': stroke(CircleCheck),
    clock: stroke(Clock),
    'refresh-cw': stroke(RefreshCw),
    'rotate-ccw': stroke(RotateCcw),
    puzzle: stroke(Puzzle),
    play: stroke(Play),
    power: stroke(Power),
    flame: stroke(Flame),
    star: stroke(Star)
};

const FALLBACK_ICON = ICONS['circle-help'];

function renderNode([tag, attributes]: IconNode[number]): string {
    const attrs = Object.entries(attributes)
        .filter(([, value]) => value !== undefined)
        .map(([name, value]) => `${name}="${esc(value)}"`)
        .join(' ');

    return `<${tag} ${attrs}/>`;
}

/**
 * Returns the inline SVG markup for a semantic icon name.
 *
 * @param name icon name
 * @param className CSS classes for the svg element
 * @param strokeWidth stroke width for outline icons
 * @returns SVG markup
 */
export function iconMarkup(name: string, className = 'size-4', strokeWidth = 2): string {
    const definition = ICONS[name] ?? FALLBACK_ICON;

    if (definition.kind === 'filled') {
        return `<svg class="${esc(className)}" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="${esc(definition.path)}"/></svg>`;
    }

    return `<svg class="${esc(className)}" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="${strokeWidth}" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${definition.node.map(renderNode).join('')}</svg>`;
}
