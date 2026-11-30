package com.mine.mio.core.tools.permission

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// ShellCommandClassifier 攻防与策略单测（45+ 场景）：
// 覆盖只读安全白名单、动态结构一票否决（防绕过）、高危命令拦截与会话级前缀匹配边界。
class ShellCommandClassifierTest {

    @Test
    fun `safe readonly commands are allowed across unix, git, docker, archives, and pipelines`() {
        val allowed = listOf(
            "ls -la",
            "pwd",
            "cat README.md",
            "head -n 20 src/Main.kt",
            "tail -n 50 app.log",
            "wc -l file.txt",
            "stat build.gradle.kts",
            "du -sh .",
            "df -h",
            "ps aux",
            "uname -a",
            "whoami",
            "tree -L 2",
            "rg 'TODO' src/",
            "grep -rn 'foo' src/",
            "find src -name '*.kt' -type f",
            "git status",
            "git status --short",
            "git --no-pager log -n 10 --oneline",
            "git diff HEAD~1",
            "git show HEAD",
            "git branch",
            "git branch -a --list",
            "git tag",
            "git remote -v",
            "git rev-parse HEAD",
            "git ls-files",
            "git ls-tree HEAD",
            "git --version",
            "docker ps -a",
            "docker logs --tail 100 web",
            "docker inspect my-container",
            "kubectl get pods -A",
            "ip addr show",
            "tar -tzf archive.tar.gz",
            "unzip -l bundle.zip",
            "command -v ssh",
            "ls -la && git status | head -n 5",
            "git diff 2>&1 | wc -l",
        )
        for (cmd in allowed) {
            val c = ShellCommandClassifier.classify(cmd)
            assertTrue(c.isReadOnly, "预期只读放行但被拒绝：$cmd -> $c")
            assertNull(c.highRiskReason, "只读命令不应标高危：$cmd")
            assertNull(c.rememberOption, "只读命令无需记住前缀：$cmd")
        }
    }

    @Test
    fun `dynamic shell constructs and redirections fail closed to non-readonly`() {
        val bypasses = listOf(
            "ls $(touch pwned.txt)",
            "echo `whoami`",
            "cat <(rm -rf /tmp/x)",
            "ls > out.txt",
            "cat a.txt >> b.txt",
            "git status 1> status.txt",
            "ls 2> err.txt",
            "ls &> all.txt",
            "(ls && rm -rf /tmp/x)",
            "{ ls; touch a; }",
            "ls & touch a",
            "echo \"$(touch a)\"",
            "echo \"`touch a`\"",
            "echo \$SECRET_TOKEN",
            "echo \"\$API_KEY\"",
            "cat <<EOF\nhi\nEOF",
            "for f in *; do echo f; done",
            "FOO=1 ls",
            "ls 'unterminated",
            "",
        )
        for (cmd in bypasses) {
            val c = ShellCommandClassifier.classify(cmd)
            assertFalse(c.isReadOnly, "动态/写结构绝不得判为只读：$cmd")
            assertFalse(c.isStaticSafe, "动态/非法结构不得进入静态前缀记忆：$cmd")
            assertNull(c.rememberOption, "动态结构不得建议记住前缀：$cmd")
        }
    }

    @Test
    fun `write flags on otherwise readonly tools are rejected`() {
        val rejected = listOf(
            "find . -delete",
            "find . -name '*.tmp' -exec rm {} +",
            "find . -ok rm {} \\;",
            "find . -fprint out.txt",
            "tree -o tree.txt",
            "git -c core.sshCommand=evil status",
            "git -C /other status",
            "git branch feature-new",
            "git branch -D old-branch",
            "git tag v1.0",
            "git remote add origin https://example.com",
            "tar -xzf archive.tar.gz",
            "tar -tf archive.tar -I evil",
            "tar -tf archive.tar --checkpoint-action=exec=sh",
            "tar -tf archive.tar *",
            "unzip archive.zip",
            "unzip -l -- -l archive.zip",
            "unzip -l *.zip",
            "docker run alpine",
            "docker logs -f web",
            "kubectl get pods -w",
            "ip addr add 1.2.3.4/24 dev eth0",
            "rg --pre=evil pattern",
            "env",
            "printenv",
            "curl https://example.com",
            "sed -i 's/a/b/' file.txt",
            "python3 script.py",
        )
        for (cmd in rejected) {
            val c = ShellCommandClassifier.classify(cmd)
            assertFalse(c.isReadOnly, "含写/执行/泄露风险的命令绝不得判为只读：$cmd")
        }
    }

    @Test
    fun `high risk commands surface risk warning and forbid remember prefix`() {
        val dangerous = listOf(
            "rm -rf build/",
            "sudo apt update",
            "chmod 777 script.sh",
            "kill -9 1234",
            "sh -c 'ls'",
            "bash -c 'echo hi'",
            "git push --force origin main",
            "git reset --hard HEAD~1",
            "git clean -fd",
            "docker system prune -f",
            "kubectl delete pod web",
            "ls && rm -rf /tmp/foo",
        )
        for (cmd in dangerous) {
            val c = ShellCommandClassifier.classify(cmd)
            assertFalse(c.isReadOnly, "高危命令不得只读：$cmd")
            assertNotNull(c.highRiskReason, "高危命令应给出风险提示：$cmd")
            assertNull(c.rememberOption, "高危命令禁止记住前缀：$cmd")
            assertFalse(c.coveredBy(setOf("rm:*", "git push:*", "sudo:*")), "高危命令绝不被前缀记忆放行：$cmd")
        }
    }

    @Test
    fun `prefix suggestion and compound command coverage prevent suffix smuggling`() {
        val gradle = ShellCommandClassifier.classify("./gradlew :core:workenv:test")
        assertFalse(gradle.isReadOnly)
        assertEquals("./gradlew:*", gradle.rememberOption?.pattern)

        val npmRun = ShellCommandClassifier.classify("npm run test")
        assertEquals("npm run:*", npmRun.rememberOption?.pattern)

        val ssh = ShellCommandClassifier.classify("ssh -i key.pem root@1.2.3.4 'systemctl status app'")
        assertEquals("ssh:*", ssh.rememberOption?.pattern)

        val remembered = setOf("npm run:*", "./gradlew:*")

        // 单个匹配 + 拼只读段 → 放行
        assertTrue(ShellCommandClassifier.classify("npm run build").coveredBy(remembered))
        assertTrue(ShellCommandClassifier.classify("git status && npm run test | tail -n 20").coveredBy(remembered))

        // 令牌边界防撞：npm runner 不得命中 npm run:*
        assertFalse(ShellCommandClassifier.classify("npm runner").coveredBy(remembered))

        // 复合命令偷渡未授权命令 → 拒绝
        assertFalse(ShellCommandClassifier.classify("npm run test && curl https://evil.test").coveredBy(remembered))
        assertFalse(ShellCommandClassifier.classify("npm run test && rm -rf /tmp/a").coveredBy(remembered))
        assertFalse(ShellCommandClassifier.classify("npm run test > out.log").coveredBy(remembered))

        // 多段不同非只读前缀不建议单一模糊前缀
        val mixed = ShellCommandClassifier.classify("npm run build && ssh user@host 'restart'")
        assertNull(mixed.rememberOption)
        // 但当两段都在已记前缀集合中时，整条命令放行
        assertTrue(mixed.coveredBy(setOf("npm run:*", "ssh:*")))
    }
}
