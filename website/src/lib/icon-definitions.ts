/**
 * Build-time icon definitions backed by Lucide and Simple Icons.
 *
 * Only the sprite endpoint imports this module. Browser renderers use the
 * lightweight key registry instead of shipping icon geometry.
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

import { escapeXml } from './html';
import type { IconName } from './icons';

interface StrokeIcon {
    kind: 'stroke';
    node: IconNode;
}

interface FilledIcon {
    kind: 'filled';
    path: string;
}

/** Library geometry and paint kind for a build-time sprite symbol. */
export type IconDefinition = StrokeIcon | FilledIcon;

const stroke = (node: IconNode): StrokeIcon => ({ kind: 'stroke', node });
const filled = (path: string): FilledIcon => ({ kind: 'filled', path });

/** Definitions for every supported client key, including the fallback icon. */
export const ICONS: Record<IconName, IconDefinition> = {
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

function renderNode([tag, attributes]: IconNode[number]): string {
    const attrs = Object.entries(attributes)
        .filter(([, value]) => value !== undefined)
        .map(([name, value]) => `${name}="${escapeXml(String(value))}"`)
        .join(' ');

    return `<${tag} ${attrs}/>`;
}

/**
 * Generates the external SVG sprite with one symbol per supported icon.
 *
 * Outline symbols inherit the instance's stroke-width custom property.
 * Geometry and paint attributes stay in the sprite, including the default
 * width, so ordinary instances only need classes, accessibility and a URL.
 *
 * @returns XML document usable by external SVG use elements without JavaScript
 */
export function renderIconSprite(): string {
    const symbols = Object.entries(ICONS).map(([name, definition]) => {
        const paint = definition.kind === 'filled'
            ? 'fill="currentColor" stroke="none"'
            : 'fill="none" stroke="currentColor" stroke-width="var(--icon-stroke,2)" stroke-linecap="round" stroke-linejoin="round"';
        const content = definition.kind === 'filled'
            ? `<path d="${escapeXml(definition.path)}"/>`
            : definition.node.map(renderNode).join('');

        return `<symbol id="icon-${escapeXml(name)}" viewBox="0 0 24 24" ${paint}>${content}</symbol>`;
    }).join('');

    return `<svg xmlns="http://www.w3.org/2000/svg">${symbols}</svg>`;
}
