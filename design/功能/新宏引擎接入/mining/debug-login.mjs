// 调试:裸页面加载 ST,看登录流落在哪(userList 是否出现 / preloader / 是否自动进 app)
import { chromium } from 'playwright-core';

const browser = await chromium.launch({ executablePath: 'C:/Program Files/Google/Chrome/Application/chrome.exe', headless: true });
const context = await browser.newContext({ baseURL: 'http://127.0.0.1:8000' });
const page = await context.newPage();
page.setDefaultTimeout(15_000);
await page.goto('/');
await page.waitForTimeout(8000);
const state = await page.evaluate(() => ({
    url: location.href,
    hasUserList: !!document.getElementById('userList'),
    userListVisible: document.getElementById('userList') ? getComputedStyle(document.getElementById('userList')).display : null,
    userSelectCount: document.querySelectorAll('#userList .userSelect').length,
    hasPreloader: !!document.getElementById('preloader'),
    loginScreenDisplay: (() => { const el = document.getElementById('login_screen'); return el ? getComputedStyle(el).display : 'no-el'; })(),
    hasContext: typeof SillyTavern?.getContext === 'function',
    userHandle: localStorage.getItem('UserAccountHandle'),
    bodyClass: document.body.className.slice(0, 200),
}));
console.log(JSON.stringify(state, null, 2));
await browser.close();
