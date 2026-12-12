# Plugin catalog website

Static Astro website built from a generated GitHub catalog snapshot.

## Local workflow and GitHub Pages

Run these commands in `website` using PowerShell:

```powershell
npm ci
# Optional: authenticate catalog API requests.
$env:GITHUB_TOKEN = "your-token"
npm run catalog
npm run dev
# Stop the dev server with Ctrl+C before continuing.
npm run check
$env:SITE_URL = "https://OWNER.github.io/REPOSITORY/"
npm run build
```

Omit the token assignment for anonymous requests. `catalog` refreshes the snapshot;
`dev` serves it locally; `check` runs Astro checks and Vitest.
`build` validates snapshot consistency before building and measures `dist` afterward;
it does not refresh GitHub data. Publish the contents of `dist`.
Set `SITE_URL` to the full deployment URL, including the repository path for project Pages;
use the root URL for a user site or custom domain.

## Inputs and snapshot policy

- `data/sources.json` lists repository `sources`, optional `discoverTopic`, and optional `discoverAllowlist` for topic discovery.
- Plugin descriptions and sections come from the author's README, without translation or generated metadata substitutes. Card previews remove formatting, not author wording.
- Released plugin metadata is read at the selected release tag and recorded as `metadataRef`. Missing or identity-mismatched tag metadata leaves compatibility unknown instead of borrowing HEAD requirements.
- `stale: true` means the refresh used fallback data or encountered incomplete/missing data; it is not an age threshold. Cached HTTP responses can be reused during outages or rate limiting.
- Failed, incomplete, or unexpectedly empty sources can retain their entries from the previous snapshot. Incomplete topic discovery retains eligible previous sources. Without recoverable data, sources may be omitted; an empty final catalog is rejected rather than replacing the snapshot.
- `data/catalog-index.json` and `public/data/catalog-index.json` contain equivalent catalog data, including release-history summaries; full README sections and release bodies live in `data/plugins/*.json`.
- The generated `data/catalog-cards.json` endpoint is a separate, locale-independent browser index for cards, filtering, and downloads. It omits release history, release bodies, and checksums, retaining the release count and README introduction.

## Publishing limits

The postbuild check counts all uncompressed files in `dist`: it warns above 700,000,000 bytes total or a 60,000-byte average plugin HTML page, and fails above 1,000,000,000 bytes total. Unsupported entries, including symbolic links, also fail measurement.

Large catalogs remain subject to GitHub API rate limits, topic-search limits (discovery requests at most 1,000 results), and GitHub Pages restrictions. A token, caching, and local size checks do not guarantee a complete fresh refresh or successful deployment.
