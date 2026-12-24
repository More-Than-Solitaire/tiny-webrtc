// The page's scripts for the tests, as the build puts them into the library (buildSrc/src/main/kotlin/PageScriptsTask.kt)
import { readFileSync } from 'node:fs';

/** The file `path` in src/commonMain */
const source = (path) => readFileSync(new URL(`../commonMain/${path}`, import.meta.url), 'utf8');

/** The script `page/${name}.js` without comments and indentation, with the constants of the Kotlin object `owner` filled in */
export function script(name, owner) {
  const kotlin = source(`kotlin/org/morethansolitaire/tinywebrtc/${owner}.kt`);
  const lines = source(`page/${name}.js`).split('\n').map((it) => it.trim()).filter((it) => it && !it.startsWith('//'));
  return lines.join('\n').replace(/\$([A-Z][A-Z_]*)/g, (_, constant) => {
    const value = new RegExp(`const val ${constant} = (?:"(.*)"|(\\d+))`).exec(kotlin);
    return value[1] ?? value[2];
  });
}

/** What the script `page/${name}.js` calls its functions and variables, but for those within a function */
export const names = (name) => Array.from(source(`page/${name}.js`).matchAll(/^(?:function|const|let) (\w+)/gm), ([, it]) => it);

/** The function `wanted` of the script `page/${name}.js` */
export const functionOf = (name, wanted) => new RegExp(`^function ${wanted}\\([\\s\\S]*?^\\}\n`, 'm').exec(source(`page/${name}.js`))[0];
