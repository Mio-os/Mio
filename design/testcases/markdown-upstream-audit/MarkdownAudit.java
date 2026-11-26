import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class MarkdownAudit {
    static String encode(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
    static String tree(Object node) throws Exception {
        Class<?> api = Class.forName("org.intellij.markdown.ast.ASTNode");
        StringBuilder out = new StringBuilder(api.getMethod("getType").invoke(node).toString());
        List<?> children = (List<?>) api.getMethod("getChildren").invoke(node);
        if (!children.isEmpty()) {
            out.append('(');
            for (Object child : children) out.append(tree(child)).append(',');
            out.append(')');
        }
        return out.toString();
    }
    public static void main(String[] args) throws Exception {
        Class<?> flavourType = Class.forName("org.intellij.markdown.flavours.MarkdownFlavourDescriptor");
        Class<?> ast = Class.forName("org.intellij.markdown.ast.ASTNode");
        Class<?> parserType = Class.forName("org.intellij.markdown.parser.MarkdownParser");
        Class<?> generator = Class.forName("org.intellij.markdown.html.HtmlGenerator");
        Class<?> renderer = Class.forName("org.intellij.markdown.html.HtmlGenerator$TagRenderer");
        Object flavour = Class.forName("org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor")
            .getConstructor().newInstance();
        Object parser = parserType.getConstructor(flavourType).newInstance(flavour);
        long sourceHooks = Arrays.stream(renderer.getMethods()).filter(m -> m.getName().equals("printHtml")
            && m.getParameterCount() == 2).count();
        System.out.println("META\tSOURCE_HOOK\t" + sourceHooks);
        for (String line : Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8)) {
            String[] fields = line.split("\t", 2);
            String source = new String(Base64.getDecoder().decode(fields[1]), StandardCharsets.UTF_8);
            try {
                Object root = parserType.getMethod("buildMarkdownTreeFromString", String.class).invoke(parser, source);
                Object htmlGenerator = generator.getConstructor(String.class, ast, flavourType, boolean.class)
                    .newInstance(source, root, flavour, false);
                String html = (String) generator.getMethod("generateHtml$default", generator, renderer, int.class, Object.class)
                    .invoke(null, htmlGenerator, null, 1, null);
                System.out.println(fields[0] + "\tOK\t" + encode(tree(root)) + "\t" + encode(html));
            } catch (InvocationTargetException failure) {
                Throwable cause = failure.getCause();
                System.out.println(fields[0] + "\tERROR\t" + encode(cause.getClass().getName() + ": " + cause.getMessage()));
            }
        }
    }
}
