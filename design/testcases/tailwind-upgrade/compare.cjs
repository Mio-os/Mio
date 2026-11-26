// CSS text comparison only. This does not load a WebView or validate pixels.
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const postcss = require('postcss');
const tw3 = require('tw3');
const tw3latest = require('tw3latest');
const tw4 = require('tw4');
const assert = require('node:assert/strict');

const classes = [
  'flex', 'items-center', 'justify-between', 'p-4', 'gap-2', 'text-sm', 'bg-blue-500',
  'text-white', 'rounded-lg', 'bg-opacity-50', 'text-opacity-50', 'flex-shrink-0',
  'shadow-sm', 'rounded-sm', 'ring', 'border', 'space-y-4', 'hover:bg-blue-500',
  '!p-4', 'bg-brand', 'bg-red-500/50', 'shrink-0',
];

const sha = (s) => crypto.createHash('sha256').update(s).digest('hex');
const directory = path.join(__dirname, 'css-output');
fs.mkdirSync(directory, {recursive: true});
const html = '<div class="' + classes.join(' ') + '"></div>';
const input3 = '@tailwind base;\n@tailwind components;\n@tailwind utilities;';

async function compile3(plugin) {
  return (await postcss([plugin({
    content: [{raw: html, extension: 'html'}],
    theme: {extend: {colors: {brand: '#123456'}}},
  })]).process(input3, {from: undefined})).css;
}

// Same built-in stylesheet set and module restriction as the official browser source.
async function compile4(extra = '') {
  const cssPaths = {
    tailwindcss: 'index.css', './theme.css': 'theme.css', './preflight.css': 'preflight.css',
    './utilities.css': 'utilities.css',
  };
  const compiler = await tw4.compile('@import "tailwindcss";\n' + extra, {
    base: '/',
    loadStylesheet: async (id, base) => {
      if (!cssPaths[id]) throw new Error('Browser build does not support import: ' + id);
      return {path: 'virtual:' + cssPaths[id], base,
        content: fs.readFileSync(require.resolve('tw4/' + cssPaths[id]), 'utf8')};
    },
    loadModule: async () => {throw new Error('Browser build does not support plugins or config files.');},
  });
  return compiler.build(classes);
}

function describe(css) {
  const root = postcss.parse(css);
  const ruleFor = (candidate) => {
    const start = '.' + candidate.replace(/[^\w-]/g, '\\$&');
    const result = [];
    root.walkRules(rule => {
      // v4 can place the class inside :where(...), e.g. space-y-4.
      const at = rule.selector.indexOf(start);
      if (at >= 0 && !/[\w-]/.test(rule.selector.slice(at + start.length, at + start.length + 1))) {
        const declarations = [];
        rule.walkDecls(d => declarations.push([d.prop, d.value, Boolean(d.important)]));
        result.push({selector: rule.selector, declarations});
      }
    });
    return result;
  };
  const theme = {};
  root.walkDecls(d => {
    if (['--radius-sm', '--shadow-sm', '--color-brand'].includes(d.prop)) theme[d.prop] = d.value;
  });
  return {bytes: Buffer.byteLength(css), sha256: sha(css),
    class_rules: Object.fromEntries(classes.map(c => [c, ruleFor(c)])), theme,
    has_hover_media: css.includes('(hover: hover)'),
    contains_oklch: css.includes('oklch('),
    contains_properties_rule: css.includes('@property'),
  };
}

(async () => {
  const outputs = {
    'v3.4.16': await compile3(tw3),
    'v3.4.19': await compile3(tw3latest),
    'v4.3.5-unmigrated-theme': await compile4(),
    'v4.3.5-css-theme': await compile4('@theme { --color-brand: #123456; }'),
  };
  const observations = {};
  for (const [label, css] of Object.entries(outputs)) {
    fs.writeFileSync(path.join(directory, label + '.css'), css);
    observations[label] = describe(css);
  }
  const old = observations['v3.4.16'], modern = observations['v4.3.5-unmigrated-theme'];
  const migrated = observations['v4.3.5-css-theme'];
  for (const c of ['flex','items-center','p-4','gap-2','text-sm','bg-blue-500','rounded-lg']) {
    assert(old.class_rules[c].length > 0, 'Old baseline missing ' + c);
    assert(modern.class_rules[c].length > 0, 'New compiler missing basic class ' + c);
  }
  for (const c of ['bg-opacity-50', 'text-opacity-50']) {
    assert(old.class_rules[c].length > 0, 'Old baseline missing deprecated ' + c);
    assert.equal(modern.class_rules[c].length, 0, 'Unexpected v4 legacy class support: ' + c);
  }
  // The 4.0 guide's deprecation list is not an exact description of 4.3.5:
  // the concrete compiler still accepts this legacy alias.
  assert(modern.class_rules['flex-shrink-0'].some(rule =>
    rule.declarations.some(([property, value]) => property === 'flex-shrink' && value === '0')));
  assert(old.class_rules['bg-brand'].length > 0);
  assert.equal(modern.class_rules['bg-brand'].length, 0);
  assert(migrated.class_rules['bg-brand'].length > 0);
  assert(!old.has_hover_media && modern.has_hover_media);
  assert(old.class_rules['space-y-4'].length > 0 && modern.class_rules['space-y-4'].length > 0);
  const result = {
    scope: 'Official compiler CSS text only; no browser runtime, device, DOM or visual acceptance.',
    inputs: {html, v3_config: {theme: {extend: {colors: {brand: '#123456'}}}},
      v4_migrated_css: '@theme { --color-brand: #123456; }'},
    observations,
    v3_patch_css_equal: outputs['v3.4.16'] === outputs['v3.4.19'],
    v3_patch_equal_ignoring_version_banner:
      outputs['v3.4.16'].replace(/tailwindcss v3\.\d+\.\d+/g, 'tailwindcss v3') ===
      outputs['v3.4.19'].replace(/tailwindcss v3\.\d+\.\d+/g, 'tailwindcss v3'),
    retained_v4_legacy_aliases: ['flex-shrink-0'],
    assertions: 'PASS: baseline controls, basic utility generation, removed opacity utilities, retained shrink alias, theme migration and hover media.',
  };
  fs.writeFileSync(path.join(__dirname, 'compiler-observations.json'), JSON.stringify(result, null, 2) + '\n');
  console.log(JSON.stringify({assertions: result.assertions, v3_patch_css_equal: result.v3_patch_css_equal,
    v3_patch_equal_ignoring_version_banner: result.v3_patch_equal_ignoring_version_banner,
    counts: Object.fromEntries(Object.entries(observations).map(([k,v]) => [k,
      {bytes:v.bytes, generated_classes:Object.values(v.class_rules).filter(x=>x.length).length}]))}, null, 2));
})().catch(error => { console.error(error); process.exitCode = 1; });
