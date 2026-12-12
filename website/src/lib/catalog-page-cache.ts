/**
 * Keeps only the requested page, reusing nodes belonging to the same entries.
 *
 * @param previous nodes of the currently displayed page
 * @param visible entries of the next page, in display order
 * @param create provides a prepared node for an entry not on the current page
 * @returns a cache containing no entries from older pages
 */
export function visiblePageCache<Entry, Node>(
    previous: ReadonlyMap<Entry, Node>,
    visible: readonly Entry[],
    create: (entry: Entry) => Node
): Map<Entry, Node> {
    const next = new Map<Entry, Node>();
    for (const entry of visible) {
        next.set(entry, previous.has(entry) ? previous.get(entry)! : create(entry));
    }
    return next;
}
