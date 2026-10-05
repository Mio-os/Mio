// frontent-test-utils.js 的 harvester 替身(仅登录管道,不触碰任何宏语义)。
//
// 为什么需要:harvest 环境(D:\Mine\st-harvest)只有 1 个无密码用户,ST 的
// singleUserLogin 会自动登录并 302 到 '/',官方 awaitST 要点击的 #userList .userSelect
// 因此从不渲染 → page.click 60s 超时。调试已证实:自动登录后 app 完全就绪
// (SillyTavern.getContext 可用、preloader 已消失)。
//
// 适配原则:官方 awaitST 逻辑逐行保留,仅把「无条件点击用户列表」改为「存在才点击」
// (多用户环境行为不变,单用户自动登录环境跳过)。宏输出仍由真实 MacroEngine.evaluate
// 在真实浏览器上下文产生 —— 零手推不受影响。
export const testSetup = {
    /**
     * Navigates to the home page without waiting for SillyTavern to load.
     * @param {Object} params
     * @param {import('@playwright/test').Page} params.page
     */
    goST: async ({ page }) => {
        await page.goto('/');
    },

    /**
     * Waits for SillyTavern to fully load by navigating to the home page and waiting for the preloader to disappear.
     * @param {Object} params
     * @param {import('@playwright/test').Page} params.page
     */
    awaitST: async ({ page }) => {
        await page.goto('/');
        // 单用户自动登录环境:用户列表可能不渲染。存在才点击(保留官方多用户行为)。
        const userSelect = page.locator('#userList .userSelect').last();
        if (await userSelect.count().catch(() => 0)) {
            await userSelect.click();
        }
        await page.waitForURL('http://127.0.0.1:8000');
        await page.waitForFunction('document.getElementById("preloader") === null', { timeout: 0 });
    },
};
