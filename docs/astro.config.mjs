import { readFileSync } from 'node:fs';

import starlight from '@astrojs/starlight';
import { defineConfig } from 'astro/config';
import linksValidator from 'starlight-links-validator';

const grammar = JSON.parse(readFileSync(new URL('../editors/vscode/syntaxes/jez.tmLanguage.json', import.meta.url), 'utf8'));

export default defineConfig({
  // The website has the documentation in this folder, so links in the pages start with `/docs/`.
  site: 'https://jezlang.org',
  base: '/docs',
  // Pages that have been split or renamed.
  redirects: {
    '/language/classes-and-traits': '/docs/language/classes/',
    '/language/records-and-enums': '/docs/language/records/',
    '/library/random-math': '/docs/library/math/',
    '/library/time-random-math': '/docs/library/math/',
  },
  integrations: [
    starlight({
      title: 'jez',
      description: 'The documentation of the jez programming language.',
      // They make the pages look like the rest of the website.
      customCss: ['./src/styles/website.css'],
      components: { SiteTitle: './src/components/SiteTitle.astro', SocialIcons: './src/components/Links.astro' },
      editLink: { baseUrl: 'https://github.com/jez-lang/jez/edit/main/docs/' },
      expressiveCode: { shiki: { langs: [grammar] } },
      plugins: [linksValidator()],
      // `node web/build.mjs docs/public/playground` makes these. Without them, the samples have no buttons.
      head: [
        { tag: 'link', attrs: { rel: 'stylesheet', href: '/docs/playground/playground.css' } },
        { tag: 'script', attrs: { type: 'module', src: '/docs/playground/samples.js' } },
      ],
      sidebar: [
        {
          label: 'Start here',
          items: [
            'index',
            'playground',
            'browser-repl',
            'start/first-program',
            'start/repl',
            'start/tour',
            'start/from-scala',
            'start/editors',
            'start/status',
          ],
        },
        {
          label: 'The language',
          items: [
            'language/basics',
            'language/numbers',
            'language/comparisons',
            'library/strings',
            'language/functions',
            'language/more-functions',
            'language/loops',
            'language/errors',
            'language/evaluation',
            'language/memory',
          ],
        },
        {
          label: 'Types',
          items: [
            'language/records',
            'language/enums',
            'language/classes',
            'language/traits',
            'language/extensions',
            'language/generics',
            'language/names-in-files',
          ],
        },
        {
          label: 'Building programs',
          items: [
            'start/projects',
            'language/files-and-packages',
            'start/packages',
            'start/tests',
            'language/services',
          ],
        },
        {
          label: 'Standard library',
          items: [
            {
              label: 'Collections',
              collapsed: true,
              items: ['library/collections', 'library/collection-methods', 'library/arrays', 'library/more-collections', 'library/spans', 'library/graphs', 'library/nearest', 'library/diff', 'library/sketches'],
            },
            {
              label: 'Numbers, time and units',
              collapsed: true,
              items: ['library/decimal', 'library/math', 'library/tensors', 'library/random', 'library/time', 'library/units'],
            },
            {
              label: 'Data and formats',
              collapsed: true,
              items: ['library/regex', 'library/text', 'library/json', 'library/json-values', 'library/json-tools', 'library/yaml', 'library/hocon', 'library/binary'],
            },
            {
              label: 'Tables',
              collapsed: true,
              items: ['library/datasets', 'library/dataset-files', 'library/time-series'],
            },
            {
              label: 'Files and programs',
              collapsed: true,
              items: ['library/files', 'library/processes', 'library/terminal'],
            },
            {
              label: 'At the same time',
              collapsed: true,
              items: ['library/concurrency', 'library/cancelling', 'library/sharing', 'library/streams'],
            },
            {
              label: 'Web and network',
              collapsed: true,
              items: ['library/http', 'library/http-client', 'library/http-streams', 'library/http-details', 'library/network'],
            },
            {
              label: 'Databases',
              collapsed: true,
              items: ['library/sql', 'library/sql-streams', 'library/migrations', 'library/sqlite-mysql'],
            },
            {
              label: 'Watching a program',
              collapsed: true,
              items: ['library/logging', 'library/telemetry'],
            },
          ],
        },
        {
          label: 'Packages',
          items: [
            'packages/overview',
            'library/avro',
            'packages/column-files',
            'packages/compression',
            'packages/duckdb',
            'packages/grpc',
            'packages/messages',
            'packages/redis',
            'packages/s3',
          ],
        },
        {
          label: 'Reference',
          items: [
            'reference/commands',
            'reference/syntax',
            'reference/annotations',
          ],
        },
        // `sbt "Test/runMain jez.ApiSite"` writes these pages.
        { label: 'API', collapsed: true, items: [{ autogenerate: { directory: 'api', collapsed: true } }] },
      ],
    }),
  ],
});
