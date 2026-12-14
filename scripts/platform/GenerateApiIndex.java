import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import javax.tools.*;

/** 以 Java 21 的语法树读取平台控制器，无需启动服务器或接触数据库。 */
class GenerateApiIndex {
    static final Path SOURCE = Path.of("backend/src/main/java/com/company/platform");
    static final Path TARGET = Path.of("docs/api/platform-endpoints.md");
    static final Pattern ROUTE = Pattern.compile("(Get|Post|Put|Patch|Delete|Request)Mapping");

    public static void main(String[] args) throws Exception {
        if (args.length > 1 || (args.length == 1 && !args[0].equals("--check")))
            throw new IllegalArgumentException("只接受 --check 或无参数");
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var groups = new TreeMap<String,List<String>>();
        var routes = new TreeSet<String>();
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8);
             var paths = Files.walk(SOURCE)) {
            var java = paths.filter(p -> p.toString().endsWith(".java")).toList();
            var task = (JavacTask)compiler.getTask(null,files,diagnostics,List.of("-proc:none"),null,
                    files.getJavaFileObjectsFromPaths(java));
            var trees = Trees.instance(task);
            for (var unit : task.parse()) {
                var file = Path.of("").toAbsolutePath().relativize(Path.of(unit.getSourceFile().toUri()))
                        .toString().replace('\\','/');
                for (var declaration : unit.getTypeDecls()) {
                    if (!(declaration instanceof ClassTree type)) continue;
                    var prefixes = List.of("");
                    for (var annotation : type.getModifiers().getAnnotations())
                        if (annotation.getAnnotationType().toString().equals("RequestMapping"))
                            prefixes = pathsOf(annotation);
                    for (var member : type.getMembers()) {
                        if (!(member instanceof MethodTree method)) continue;
                        for (var annotation : method.getModifiers().getAnnotations()) {
                            var match = ROUTE.matcher(annotation.getAnnotationType().toString());
                            if (!match.matches()) continue;
                            var group = groups.computeIfAbsent(type.getSimpleName().toString(), key -> new ArrayList<>());
                            var verbs = match.group(1).equals("Request")
                                    ? Pattern.compile("RequestMethod\\.([A-Z]+)").matcher(annotation.toString())
                                        .results().map(r -> r.group(1)).toList()
                                    : List.of(match.group(1).toUpperCase(Locale.ROOT));
                            if (verbs.isEmpty()) throw new IllegalStateException("请补充 HTTP 方法规则 " + annotation);
                            var position = trees.getSourcePositions().getStartPosition(unit,method);
                            long line = unit.getLineMap().getLineNumber(position);
                            var note = trees.getDocComment(TreePath.getPath(unit,method));
                            var description = note == null ? "" : " "+note.strip().replaceAll("\\s+"," ")
                                    .replace("|","｜").replace("<","&lt;").replace(">","&gt;").replace("；","。");
                            for (var prefix : prefixes) for (var suffix : pathsOf(annotation)) for (var verb : verbs) {
                                var route = verb+" "+prefix+suffix;
                                if (!routes.add(route)) throw new IllegalStateException("重复路由 "+route);
                                group.add("| "+verb+" | `"+(prefix+suffix).replace("|","\\|")+"` | "
                                        +input(method,annotation)+" | "+output(method,annotation)+" | ["
                                        +method.getName()+"](../../"+file+"#L"+line+")"+description+" |");
                            }
                        }
                    }
                }
            }
        }
        for (var issue : diagnostics.getDiagnostics())
            if (issue.getKind()==Diagnostic.Kind.ERROR) throw new IllegalStateException(issue.toString());
        long publicApi = routes.stream().filter(s -> s.contains(" /api/v1/")).count();
        var document = new StringBuilder("# 平台 HTTP 接口清单\n\n")
                .append("由 [GenerateApiIndex.java](../../scripts/platform/GenerateApiIndex.java) 生成，")
                .append("重新生成与核验方法见[接口设计说明](platform-api.md)。\n\n")
                .append("以 HTTP 方法和完整路径计，共 ").append(groups.size()).append(" 个控制器、")
                .append(routes.size()).append(" 条映射，其中 ").append(publicApi).append(" 条在 `/api/v1/` 下。")
                .append("同一方法的不同入口各列一行。仅列平台启动包，不含独立档案应用、静态文件和框架自动响应。\n\n")
                .append("花括号表示路径变量。输入栏摘录声明的查询参数与正文形式，通用请求头、业务校验和错误返回见接口设计说明。")
                .append("“见实现”表示参数由处理方法或服务读取，不能据此推断免验证。输出栏按控制器声明标识成功时的交付形式。")
                .append("点击方法名跳转到源码。说明摘自方法注释，权限以服务端实时检查为准。\n\n")
                .append("| 控制器 | 路由数 |\n| --- | ---: |\n");
        groups.forEach((name,rows) -> document.append("| [").append(name).append("](#")
                .append(name.toLowerCase(Locale.ROOT)).append(") | ").append(rows.size()).append(" |\n"));
        groups.forEach((name,rows) -> document.append("\n## ").append(name)
                .append("\n\n| 方法 | 完整路径 | 输入 | 输出 | 实现和说明 |\n| --- | --- | --- | --- | --- |\n")
                .append(String.join("\n",rows)).append("\n"));
        if (args.length == 0) Files.writeString(TARGET,document);
        else if (!Files.readString(TARGET).replace("\r\n","\n").contentEquals(document))
            throw new IllegalStateException("接口清单与源码不一致，请重新生成");
        System.out.printf("%d controllers, %d routes, %d /api/v1/%n",groups.size(),routes.size(),publicApi);
    }

    /** 只读取路径字面量，避免把 produces/consumes 的媒体类型当成 URL。 */
    static List<String> pathsOf(AnnotationTree mapping) {
        for (var argument : mapping.getArguments()) {
            if (argument instanceof AssignmentTree pair) {
                if (!Set.of("value","path").contains(pair.getVariable().toString())) continue;
                argument = pair.getExpression();
            }
            var values = argument instanceof NewArrayTree array ? array.getInitializers() : List.of(argument);
            return values.stream().map(v -> (String)((LiteralTree)v).getValue()).toList();
        }
        return List.of("");
    }

    /** 流式读入与内部网关不一定声明 RequestBody，只采集当前实现可确定的字段。 */
    static String input(MethodTree method,AnnotationTree mapping) {
        var parts = new ArrayList<String>();
        var body = method.getBody().toString();
        for (var parameter : method.getParameters()) {
            for (var annotation : parameter.getModifiers().getAnnotations()) {
                var tag = annotation.getAnnotationType().toString();
                if (tag.equals("RequestBody")) parts.add(parameter.getType().toString().equals("byte[]") ? "字节流" : "JSON");
                if (tag.equals("RequestParam")) {
                    if (!parameter.getType().toString().contains("Map"))
                        parts.add("查询 " + parameter.getName());
                    else {
                        var fields = Pattern.compile("Inputs\\.only\\("+parameter.getName()+", ([^)]+)\\)").matcher(body);
                        parts.add(fields.find() ? "查询 "+fields.group(1).replace("\"","") : "查询参数表");
                    }
                }
            }
        }
        if (parts.stream().noneMatch(p -> p.equals("字节流") || p.equals("JSON"))) {
            if (mapping.toString().contains("consumes") || body.contains(".getInputStream(")) parts.add("请求流");
            else if (body.contains("body(r)")) parts.add("JSON");
        }
        return parts.isEmpty() ? "见实现" : String.join("、",parts);
    }

    static String output(MethodTree method,AnnotationTree mapping) {
        var result = method.getReturnType().toString();
        if (result.equals("String")) return "页面 / 文本";
        if (result.equals("void")) return "直接响应";
        if (mapping.toString().contains("image/png")) return "PNG";
        if (result.contains("byte[]") || result.contains("Resource")) return "二进制";
        if (result.startsWith("ResponseEntity")) return "按响应头";
        return "JSON";
    }
}
