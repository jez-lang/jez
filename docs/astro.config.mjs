import { readFileSync } from 'node:fs';

import starlight from '@astrojs/starlight';
import { defineConfig } from 'astro/config';
import linksValidator from 'starlight-links-validator';

const grammar = JSON.parse(readFileSync(new URL('./src/jez.tmLanguage.json', import.meta.url), 'utf8'));

const planned = { text: 'Planned', variant: 'caution' };

export default defineConfig({
  // GitHub Pages serves the site from here, so links in the pages start with `/jez/`.
  site: 'https://miloszszymczak.github.io',
  base: '/jez',
  integrations: [
    starlight({
      title: 'jez',
      description: 'The documentation of the jez programming language.',
      social: [{ icon: 'github', label: 'GitHub', href: 'https://github.com/miloszszymczak/jez' }],
      editLink: { baseUrl: 'https://github.com/miloszszymczak/jez/edit/main/docs/' },
      expressiveCode: { shiki: { langs: [grammar] } },
      plugins: [linksValidator()],
      sidebar: [
        {
          label: 'Start here',
          items: ['index', 'start/first-program', 'start/status'],
        },
        {
          label: 'Language',
          items: [
            'language/basics',
            'language/functions',
            'language/records-and-enums',
            'language/classes-and-traits',
            'language/generics',
            'language/loops',
            'language/errors',
            { slug: 'language/files-and-packages', badge: planned },
            'language/memory',
          ],
        },
        {
          label: 'Standard library',
          items: [
            'library/arrays',
            'library/strings',
            'library/collections',
            'library/datasets',
            { slug: 'library/files', badge: planned },
            { slug: 'library/concurrency', badge: planned },
            { slug: 'library/time-random-math', badge: planned },
          ],
        },
      ],
    }),
  ],
});
