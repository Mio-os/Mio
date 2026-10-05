// 探针:活体 ST 引擎跑时间宏,实测 locale 输出形态(坐实 D7,零手推)。
import { chromium } from 'playwright-core';

const browser = await chromium.launch({ executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe', headless: true });
const context = await browser.newContext({ baseURL: 'http://127.0.0.1:8000' });
const page = await context.newPage();
page.setDefaultTimeout(30_000);
await page.goto('/');
await page.waitForFunction('document.getElementById("preloader") === null', { timeout: 0 });

const inputs = ['{{time}}', '{{date}}', '{{weekday}}', '{{isotime}}', '{{isodate}}', '{{datetimeformat::dddd, MMMM Do YYYY, h:mm:ss a}}', '{{time::UTC+0}}'];
const out = {};
for (const input of inputs) {
    out[input] = await page.evaluate(async (inp) => {
        const { MacroEngine } = await import('./scripts/macros/engine/MacroEngine.js');
        const { MacroEnvBuilder } = await import('./scripts/macros/engine/MacroEnvBuilder.js');
        const env = MacroEnvBuilder.buildFromRawEnv({ content: inp, name1Override: 'User', name2Override: 'Character' });
        return await MacroEngine.evaluate(inp, env);
    }, input);
}
// 直接读浏览器里 moment 的当前 locale,一锤定音
const locale = await page.evaluate(async () => {
    const { moment } = await import('./lib.js');
    return { locale: moment.locale(), LT: moment.localeData().longDateFormat('LT'), LL: moment.localeData().longDateFormat('LL'), dddd: moment().format('dddd') };
});
console.log(JSON.stringify({ macroOutputs: out, momentLocale: locale }, null, 2));
await browser.close();
