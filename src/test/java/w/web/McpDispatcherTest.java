package w.web;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import net.bytebuddy.agent.ByteBuddyAgent;
import w.Global;
import w.core.Engine;
import w.web.message.ChangeBodyMessage;
import w.web.message.ChangeResultMessage;
import w.util.RequestUtils;

import java.util.HashSet;
import java.lang.instrument.Instrumentation;

public class McpDispatcherTest {
    @org.junit.jupiter.api.Test
    void resolvesLegacyAndNamedEngines() {
        Engine[] expected = {Engine.JAVASSIST, Engine.ASM, Engine.GROOVY};
        for (int i = 0; i < expected.length; i++) {
            String legacy = "{\"mode\":" + i + "}";
            String named = "{\"engine\":\"" + expected[i].label() + "\"}";
            Assertions.assertEquals(expected[i], JSON.parseObject(legacy, ChangeBodyMessage.class).resolveEngine());
            Assertions.assertEquals(expected[i], JSON.parseObject(legacy, ChangeResultMessage.class).resolveEngine());
            Assertions.assertEquals(expected[i], JSON.parseObject(named, ChangeBodyMessage.class).resolveEngine());
            Assertions.assertEquals(expected[i], JSON.parseObject(named, ChangeResultMessage.class).resolveEngine());
        }
        Assertions.assertEquals(Engine.ASM, Engine.replacement(" ASM ", 1));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Engine.replacement("asm", 0));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Engine.replacement(null, 3));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Engine.replacement("kotlin", null));
        Assertions.assertEquals(Engine.JANINO, Engine.exec(null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Engine.exec("asm"));
    }

    private final McpDispatcher dispatcher = new McpDispatcher();

    static String previewFixture(String input) {
        return String.valueOf(input.length());
    }

    @Test
    void previewsMethodAndCalleeWithoutInstalling() throws Exception {
        Instrumentation previous = Global.instrumentation;
        try {
            Global.instrumentation = ByteBuddyAgent.install();
            JSONObject args = new JSONObject();
            args.put("className", getClass().getName());
            args.put("method", "previewFixture");
            args.put("paramTypes", java.util.Collections.singletonList("java.lang.String"));
            for (String expected : new String[]{"java.lang.String", "int"}) {
                String request = "{'jsonrpc':'2.0','id':1,'method':'tools/call','params':"
                        + "{'name':'change_return_types','arguments':" + args.toJSONString() + "}}";
                JSONObject result = JSON.parseObject(globalJson(dispatcher.dispatch(request)))
                        .getJSONObject("result").getJSONObject("structuredContent");
                Assertions.assertEquals(java.util.Collections.singletonList(expected), result.getJSONArray("data"));
                args.put("innerClassName", "*");
                args.put("innerMethod", "length");
            }
        } finally {
            Global.instrumentation = previous;
        }
    }

    @Test
    void missingKotlinExplainsInstallationWithoutDownloading(@org.junit.jupiter.api.io.TempDir java.nio.file.Path empty)
            throws Exception {
        String previous = System.setProperty("swapper.kotlin.dir", empty.toString());
        try {
            String request = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"kotlin_plugin\",\"arguments\":{}}}";
            JSONObject result = JSON.parseObject(globalJson(dispatcher.dispatch(request)))
                    .getJSONObject("result").getJSONObject("structuredContent").getJSONObject("data");
            Assertions.assertEquals("missing", result.getString("state"));
            String exec = request.replace("kotlin_plugin", "exec")
                    .replace("\"arguments\":{}", "\"arguments\":{\"engine\":\"kotlin\",\"body\":\"fun exec() = 1\"}");
            JSONObject failure = JSON.parseObject(globalJson(dispatcher.dispatch(exec)))
                    .getJSONObject("result").getJSONObject("structuredContent");
            Assertions.assertFalse(failure.getBooleanValue("success"));
            String message = failure.getString("message");
            Assertions.assertTrue(message.contains("Kotlin support missing"), message);
            if (result.getBooleanValue("canDownload")) {
                Assertions.assertTrue(message.contains(result.getString("command")), message);
                Assertions.assertTrue(message.contains("wget") && message.contains("Download Kotlin support"), message);
                Assertions.assertTrue(message.contains(empty.toString()), message);
            }
            Assertions.assertTrue(empty.toFile().list().length == 0);
        } finally {
            if (previous == null) System.clearProperty("swapper.kotlin.dir");
            else System.setProperty("swapper.kotlin.dir", previous);
        }
    }

    @Test
    void rejectsRemovedWatchArgumentsBeforeInstallation() throws Exception {
        for (String tool : new String[]{"watch", "outer_watch"}) {
            for (String key : new String[]{"ognl", "variables"}) {
                String request = "{\"jsonrpc\":\"2.0\",\"id\":\"legacy\",\"method\":\"tools/call\","
                        + "\"params\":{\"name\":\"" + tool + "\",\"arguments\":{\"" + key + "\":\"\"}}}";
                JSONObject response = JSON.parseObject(globalJson(new McpDispatcher().dispatch(request)));
                JSONObject result = response.getJSONObject("result");
                Assertions.assertTrue(result.getBoolean("isError"));
                Assertions.assertTrue(result.toString().contains("Use groovy"));
            }
        }
    }

    @Test
    void groovyLibraryManagementRoundTrip() throws Exception {
        JSONObject draft = new JSONObject();
        draft.put("namespace", "mcpLibrary");
        draft.put("source", "def add(a,b){a+b}; def field(){42}");
        try {
            draft.put("action","validate");
            Assertions.assertTrue(libraryCall(draft).getBooleanValue("success"));
            draft.put("action","run");
            draft.put("function","add");
            draft.put("args", JSON.parseArray("[3,4]"));
            Assertions.assertEquals("7",libraryCall(draft).getJSONObject("data").getString("value"));
            draft.put("action","publish");
            Assertions.assertTrue(libraryCall(draft).getBooleanValue("success"));
            draft.put("action","list");
            Assertions.assertTrue(libraryCall(draft).getJSONArray("data").stream()
                    .anyMatch(item -> "mcpLibrary".equals(((JSONObject)item).getString("namespace"))));
        } finally {
            draft.put("action","unload");
            libraryCall(draft);
        }
    }

    @Test
    void mbeanListAndReadRoundTrip() throws Exception {
        JSONObject list = toolCall("mbean", JSON.parseObject("{'query':'java.lang:*'}"));
        Assertions.assertTrue(list.getBooleanValue("success"), list.toString());
        Assertions.assertTrue(list.getJSONObject("data").getJSONArray("mbeans").stream()
                .anyMatch(item -> "java.lang:type=Memory".equals(((JSONObject) item).getString("objectName"))));

        JSONObject read = toolCall("mbean", JSON.parseObject(
                "{'action':'read','objectName':'java.lang:type=Memory','attributes':['HeapMemoryUsage']}"));
        Assertions.assertTrue(read.getBooleanValue("success"), read.toString());
        JSONArray attributes = read.getJSONObject("data").getJSONArray("mbeans").getJSONObject(0).getJSONArray("attributes");
        Assertions.assertEquals(1, attributes.size());
        Assertions.assertTrue(attributes.getJSONObject(0).getJSONObject("value").getLongValue("used") > 0);

        for (String bad : new String[]{"{'action':'invoke'}", "{'action':'read'}", "{'limit':0}",
                "{'action':'read','objectName':'missing:type=None'}", "{'action':'read','objectName':'not a name'}"}) {
            JSONObject failure = toolCall("mbean", JSON.parseObject(bad));
            Assertions.assertFalse(failure.getBooleanValue("success"), bad);
            Assertions.assertFalse(failure.getString("message").isEmpty(), bad);
        }
    }

    @Test
    void mbeanWriteSetsAndInvokes() throws Exception {
        String target = "'objectName':'java.lang:type=Memory'";
        JSONObject set = toolCall("mbean_write", JSON.parseObject("{'action':'set'," + target
                + ",'attribute':'Verbose','value':false}"));
        Assertions.assertTrue(set.getBooleanValue("success"), set.toString());
        Assertions.assertEquals(false, set.getJSONObject("data").getJSONObject("attribute").get("value"));
        JSONObject invoke = toolCall("mbean_write", JSON.parseObject("{'action':'invoke'," + target + ",'operation':'gc'}"));
        Assertions.assertTrue(invoke.getBooleanValue("success"), invoke.toString());
        Assertions.assertTrue(invoke.getJSONObject("data").getBooleanValue("void"));
        for (String bad : new String[]{"'attribute':'Verbose'", "'attribute':'Verbose','action':'set'", "'action':'read'"}) {
            Assertions.assertFalse(toolCall("mbean_write", JSON.parseObject("{" + target + "," + bad + "}"))
                    .getBooleanValue("success"), bad);
        }
    }

    private JSONObject libraryCall(JSONObject args) throws Exception {
        return toolCall("groovy_library", args);
    }

    private JSONObject toolCall(String name, JSONObject args) throws Exception {
        JSONObject request = new JSONObject();
        request.put("jsonrpc","2.0");
        request.put("id","tool-test");
        request.put("method","tools/call");
        JSONObject params = new JSONObject();
        params.put("name",name);
        params.put("arguments",args);
        request.put("params",params);
        return JSON.parseObject(globalJson(dispatcher.dispatch(request.toJSONString())))
                .getJSONObject("result").getJSONObject("structuredContent");
    }

    @Test
    public void initializeShouldReturnToolsCapability() throws Exception {
        JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\"}")));

        Assertions.assertEquals("2.0", response.getString("jsonrpc"));
        Assertions.assertEquals(1, response.getInteger("id"));
        Assertions.assertNotNull(response.getJSONObject("result").getJSONObject("capabilities").getJSONObject("tools"));
        Assertions.assertEquals("JVMByteSwapTool", response.getJSONObject("result").getJSONObject("serverInfo").getString("name"));
    }

    @Test
    public void toolsListShouldExposeMcpTools() throws Exception {
        JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch("{\"jsonrpc\":\"2.0\",\"id\":\"tools\",\"method\":\"tools/list\"}")));

        JSONArray tools = response.getJSONObject("result").getJSONArray("tools");
        Assertions.assertTrue(tools.stream().map(it -> ((JSONObject) it).getString("name")).anyMatch("watch"::equals));
        Assertions.assertTrue(tools.stream().map(it -> ((JSONObject) it).getString("name")).anyMatch("reset"::equals));
        Assertions.assertTrue(tools.stream().map(it -> ((JSONObject) it).getString("name")).anyMatch("list_transformers"::equals));
        Assertions.assertTrue(tools.stream().map(it -> ((JSONObject) it).getString("name")).anyMatch("find_subclasses"::equals));
        Assertions.assertTrue(tools.stream().map(it -> ((JSONObject) it).getString("name")).anyMatch("list_classloaders"::equals));
        for (String name : new String[]{"watch", "outer_watch", "line_watch"}) {
            JSONObject props = findTool(tools, name).getJSONObject("inputSchema").getJSONObject("properties");
            Assertions.assertEquals("string", props.getJSONObject("script").getString("type"));
            Assertions.assertEquals("string", props.getJSONObject("groovy").getString("type"));
            if ("line_watch".equals(name)) {
                Assertions.assertFalse(props.containsKey("scriptOnly"), "a line script always replaces the output");
            } else {
                Assertions.assertEquals("boolean", props.getJSONObject("scriptOnly").getString("type"));
            }
            Assertions.assertFalse(props.containsKey("libraryFields"));
            Assertions.assertFalse(props.containsKey("ognl"));
            Assertions.assertFalse(props.containsKey("variables"));
            Assertions.assertFalse(findTool(tools, name).getString("description").contains("ognl"));
            String description = props.getJSONObject("groovy").getString("description");
            Assertions.assertTrue(description.contains("ctx") && description.contains("mdc"));
            Assertions.assertEquals(!"watch".equals(name), description.contains("locals"));
        }
        for (String name : new String[]{"watch", "outer_watch", "trace"}) {
            Assertions.assertEquals("integer", findTool(tools, name).getJSONObject("inputSchema")
                    .getJSONObject("properties").getJSONObject("maxHit").getString("type"));
        }
        JSONObject line = findTool(tools, "line_watch").getJSONObject("inputSchema");
        Assertions.assertEquals("[\"signature\",\"line\"]", line.getJSONArray("required").toString());
        for (String key : new String[]{"line", "maxHit", "printFormat", "depthForJson"}) {
            Assertions.assertEquals("integer", line.getJSONObject("properties").getJSONObject(key).getString("type"));
        }
        Assertions.assertNotNull(line.getJSONObject("properties").getJSONObject("classLoaderHash"));
        JSONObject mbean = findTool(tools, "mbean");
        Assertions.assertTrue(mbean.getString("description").contains("read-only"));
        Assertions.assertEquals("[\"list\",\"read\"]", mbean.getJSONObject("inputSchema").getJSONObject("properties")
                .getJSONObject("action").getJSONArray("enum").toString());
        JSONObject mbeanWrite = findTool(tools, "mbean_write");
        Assertions.assertTrue(mbeanWrite.getString("description").contains("Ask the user to confirm"));
        Assertions.assertEquals("[\"action\",\"objectName\"]",
                mbeanWrite.getJSONObject("inputSchema").getJSONArray("required").toString());
        JSONObject monitorSchema = findTool(tools, "monitor").getJSONObject("inputSchema");
        Assertions.assertEquals("integer", monitorSchema.getJSONObject("properties")
                .getJSONObject("duration").getString("type"));
        Assertions.assertEquals("[\"signature\"]", monitorSchema.getJSONArray("required").toString());
        JSONObject watch = findTool(tools, "watch");
        Assertions.assertNotNull(watch);
        Assertions.assertNotNull(watch.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("depthForJson"));
        Assertions.assertNotNull(watch.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("classLoaderHash"));
        for (String toolName : new String[]{"outer_watch", "trace", "change_body",
                "change_result", "replace_class", "decompile"}) {
            Assertions.assertNotNull(findTool(tools, toolName).getJSONObject("inputSchema")
                    .getJSONObject("properties").getJSONObject("classLoaderHash"), toolName);
        }
        JSONObject decompile = findTool(tools, "decompile");
        Assertions.assertTrue(decompile.getString("description").contains("line mapping"));
        Assertions.assertTrue(decompile.getString("description").contains("outer_watch"));

        JSONObject readLogs = findTool(tools, "read_logs");
        Assertions.assertNotNull(readLogs);
        Assertions.assertNotNull(readLogs.getJSONObject("inputSchema").getJSONObject("properties").getJSONObject("logId"));
        Assertions.assertNull(readLogs.getJSONObject("inputSchema").getJSONObject("properties").getJSONObject("id"));
        Assertions.assertTrue(readLogs.getJSONObject("inputSchema").getJSONArray("required").contains("logId"));

        JSONObject outerWatch = findTool(tools, "outer_watch");
        Assertions.assertNotNull(outerWatch);
        Assertions.assertTrue(outerWatch.getString("description").contains("*#methodName"));
        Assertions.assertTrue(outerWatch.getString("description").contains("data.inspectedCalls"));
        Assertions.assertTrue(outerWatch.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("innerSignature")
                .getString("description")
                .contains("*#methodName"));
        Assertions.assertNotNull(outerWatch.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("depthForJson"));
        Assertions.assertNotNull(outerWatch.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("printLvt"));

        for (String name : new String[]{"change_body", "change_result"}) {
            String warning = findTool(tools, name).getString("description");
            Assertions.assertTrue(warning.contains("converts return values at runtime"));
            Assertions.assertTrue(warning.contains("caller gets an exception"));
            Assertions.assertTrue(warning.contains("Test before using in production"));
            Assertions.assertTrue(warning.contains("ASM or Javassist"));
            JSONObject props = findTool(tools, name).getJSONObject("inputSchema").getJSONObject("properties");
            Assertions.assertTrue(props.getJSONObject("mode").getString("description").contains("2 means Groovy (default)"));
            Assertions.assertTrue(props.getJSONObject("body").getString("description").contains("Groovy (default)"));
            Assertions.assertEquals("groovy", props.getJSONObject("engine").getString("default"));
        }
        Assertions.assertEquals(Engine.GROOVY, JSON.parseObject("{}", ChangeBodyMessage.class).resolveEngine());
        Assertions.assertEquals(Engine.GROOVY, JSON.parseObject("{}", ChangeResultMessage.class).resolveEngine());
        JSONObject changeResult = findTool(tools, "change_result");
        Assertions.assertTrue(changeResult.getJSONObject("inputSchema").getJSONObject("properties").containsKey("includeNested"));
        Assertions.assertNotNull(changeResult);
        Assertions.assertTrue(changeResult.getString("description").contains("$proceed()"));
        Assertions.assertTrue(changeResult.getString("description").contains("$_ = xxx"));
        Assertions.assertTrue(changeResult.getString("description")
                .contains("w.bridge.DiagnosticBridge.info"));
        Assertions.assertTrue(changeResult.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("body")
                .getString("description")
                .contains("$1 = newValue; $_ = $proceed();"));
        Assertions.assertTrue(changeResult.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("body")
                .getString("description")
                .contains("w.bridge.DiagnosticBridge.info"));

        String groovyResultBody = changeResult.getJSONObject("inputSchema")
                .getJSONObject("properties").getJSONObject("body").getString("description");
        Assertions.assertTrue(groovyResultBody.contains("zero or more times"));
        Assertions.assertTrue(groovyResultBody.contains("there is no automatic retry"));
        Assertions.assertTrue(groovyResultBody.contains("script return value is discarded"));

        for (String tool : new String[]{"watch", "outer_watch", "line_watch"}) {
            JSONObject engine = findTool(tools, tool).getJSONObject("inputSchema")
                    .getJSONObject("properties").getJSONObject("engine");
            Assertions.assertEquals("groovy", engine.getString("default"));
            Assertions.assertTrue(engine.getJSONArray("enum").contains("kotlin"));
            Assertions.assertEquals("object", findTool(tools, tool).getJSONObject("inputSchema")
                    .getJSONObject("properties").getJSONObject("libraries").getString("type"));
        }
        JSONObject eval = findTool(tools, "eval");
        Assertions.assertNotNull(eval);
        Assertions.assertEquals("[\"groovy\"]", eval.getJSONObject("inputSchema").getJSONObject("properties")
                .getJSONObject("engine").getJSONArray("enum").toJSONString());
        Assertions.assertThrows(IllegalArgumentException.class, () -> Engine.eval("kotlin"));
        Assertions.assertTrue(eval.getString("description").contains("ctx.getBean"));
        Assertions.assertTrue(eval.getString("description").contains("interactive binding"));
        Assertions.assertTrue(eval.getJSONObject("inputSchema")
                .getJSONObject("properties")
                .getJSONObject("body")
                .getString("description")
                .contains("variables assigned in one eval call remain available"));
        Assertions.assertNotNull(eval.getJSONObject("inputSchema")
                .getJSONObject("properties").getJSONObject("classLoaderHash"));

        JSONObject exec = findTool(tools, "exec");
        Assertions.assertTrue(exec.getJSONObject("inputSchema").getJSONObject("properties")
                .getJSONObject("engine").getJSONArray("enum").contains("kotlin"));
        Assertions.assertNotNull(exec.getJSONObject("inputSchema")
                .getJSONObject("properties").getJSONObject("classLoaderHash"));

        JSONObject findSubclasses = findTool(tools, "find_subclasses");
        Assertions.assertNotNull(findSubclasses);
        Assertions.assertNotNull(findSubclasses.getJSONObject("inputSchema").getJSONObject("properties").getJSONObject("className"));
        Assertions.assertTrue(findSubclasses.getJSONObject("inputSchema").getJSONArray("required").contains("className"));

        JSONObject listClassloaders = findTool(tools, "list_classloaders");
        Assertions.assertNotNull(listClassloaders);
        Assertions.assertFalse(listClassloaders.getJSONObject("inputSchema")
                .getJSONArray("required").contains("className"));
    }

    @Test
    public void unsupportedToolShouldReturnToolErrorPayload() throws Exception {
        JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch("{\"jsonrpc\":\"2.0\",\"id\":\"bad\",\"method\":\"tools/call\",\"params\":{\"name\":\"missing\",\"arguments\":{}}}")));

        JSONObject result = response.getJSONObject("result");
        Assertions.assertTrue(result.getBoolean("isError"));
        Assertions.assertFalse(result.getJSONObject("structuredContent").getBoolean("success"));
        Assertions.assertEquals("unsupported tool: missing", result.getJSONObject("structuredContent").getString("message"));
    }

    @Test
    public void readLogsShouldReturnMatchingTraceLogs() throws Exception {
        String traceId = "read-log-test-" + System.nanoTime();
        long since = System.currentTimeMillis() - 1;
        RequestUtils.initRequestCtx(traceId);
        try {
            Global.info("read logs test message");
        } finally {
            RequestUtils.clearRequestCtx();
        }

        String request = "{\"jsonrpc\":\"2.0\",\"id\":\"reader\",\"method\":\"tools/call\",\"params\":{\"name\":\"read_logs\",\"arguments\":{\"logId\":\""
                + traceId + "\",\"since\":" + since + ",\"maxLines\":10}}}";
        JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch(request)));

        JSONObject structuredContent = response.getJSONObject("result").getJSONObject("structuredContent");
        Assertions.assertTrue(structuredContent.getBoolean("success"));
        JSONArray logs = structuredContent.getJSONArray("data");
        Assertions.assertFalse(logs.isEmpty());
        JSONObject log = logs.getJSONObject(0);
        Assertions.assertEquals(traceId, log.getString("id"));
        Assertions.assertEquals("read logs test message", log.getString("content"));
    }

    @Test
    public void readLogsShouldRequireId() throws Exception {
        JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch("{\"jsonrpc\":\"2.0\",\"id\":\"reader\",\"method\":\"tools/call\",\"params\":{\"name\":\"read_logs\",\"arguments\":{}}}")));

        JSONObject structuredContent = response.getJSONObject("result").getJSONObject("structuredContent");
        Assertions.assertFalse(structuredContent.getBoolean("success"));
        Assertions.assertTrue(structuredContent.getString("message").contains("logId is required"));
    }

    @Test
    public void toolArgumentLogIdShouldBecomeLogTraceId() throws Exception {
        String traceId = "argument-id-test-" + System.nanoTime();
        JSONObject args = new JSONObject();
        args.put("logId", "  " + traceId + "  ");

        Assertions.assertEquals(traceId, dispatcher.resolveTraceId(args, "json-rpc-envelope-id"));
    }

    @Test
    public void findSubclassesShouldReturnLoadedAssignableClasses() throws Exception {
        Global.allLoadedClasses.computeIfAbsent(TestParent.class.getName(), it -> new HashSet<>()).add(TestParent.class);
        Global.allLoadedClasses.computeIfAbsent(TestChild.class.getName(), it -> new HashSet<>()).add(TestChild.class);
        try {
            long since = System.currentTimeMillis() - 1;
            String request = "{\"jsonrpc\":\"2.0\",\"id\":\"find-subclasses\",\"method\":\"tools/call\",\"params\":{\"name\":\"find_subclasses\",\"arguments\":{\"className\":\""
                    + TestParent.class.getName() + "\"}}}";
            JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch(request)));

            JSONObject structuredContent = response.getJSONObject("result").getJSONObject("structuredContent");
            Assertions.assertTrue(structuredContent.getBoolean("success"));
            JSONArray data = structuredContent.getJSONArray("data");
            Assertions.assertTrue(data.stream()
                    .map(it -> (JSONObject) it)
                    .anyMatch(it -> TestChild.class.getName().equals(it.getString("className"))
                            && it.getString("classLoader") != null));

            String readLogsRequest = "{\"jsonrpc\":\"2.0\",\"id\":\"reader\",\"method\":\"tools/call\",\"params\":{\"name\":\"read_logs\",\"arguments\":{\"logId\":\"find-subclasses\",\"since\":"
                    + since + ",\"maxLines\":10}}}";
            JSONObject readLogsResponse = JSON.parseObject(globalJson(dispatcher.dispatch(readLogsRequest)));
            JSONArray logs = readLogsResponse.getJSONObject("result").getJSONObject("structuredContent").getJSONArray("data");
            Assertions.assertTrue(logs.stream()
                    .map(it -> ((JSONObject) it).getString("content"))
                    .anyMatch(content -> content.contains("find_subclasses " + TestParent.class.getName())
                            && content.contains(TestChild.class.getName())));
        } finally {
            Global.allLoadedClasses.getOrDefault(TestParent.class.getName(), new HashSet<>()).remove(TestParent.class);
            Global.allLoadedClasses.getOrDefault(TestChild.class.getName(), new HashSet<>()).remove(TestChild.class);
        }
    }

    @Test
    public void listClassloadersShouldReturnStructuredLoaderDetails() throws Exception {
        Instrumentation previous = Global.instrumentation;
        Global.instrumentation = ByteBuddyAgent.install();
        try {
            String request = "{\"jsonrpc\":\"2.0\",\"id\":\"loaders\",\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"list_classloaders\",\"arguments\":"
                    + "{\"className\":\"java.lang.String\"}}}";
            JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch(request)));
            JSONObject structuredContent =
                    response.getJSONObject("result").getJSONObject("structuredContent");
            Assertions.assertTrue(structuredContent.getBoolean("success"));
            JSONObject target = structuredContent.getJSONArray("data").getJSONObject(0);
            Assertions.assertEquals("java.lang.String", target.getString("className"));
            Assertions.assertEquals("0", target.getString("classLoaderHash"));
            Assertions.assertEquals("bootstrap", target.getString("classLoaderName"));
            Assertions.assertNotNull(target.get("modifiable"));
            Assertions.assertTrue(target.containsKey("parentClassLoader"));
            Assertions.assertTrue(target.containsKey("codeSource"));
        } finally {
            Global.instrumentation = previous;
        }
    }

    @Test
    public void listClassloadersWithoutClassNameShouldEnumerateJvmLoaders() throws Exception {
        Instrumentation previous = Global.instrumentation;
        Global.instrumentation = ByteBuddyAgent.install();
        try {
            String request = "{\"jsonrpc\":\"2.0\",\"id\":\"all-loaders\",\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"list_classloaders\",\"arguments\":{}}}";
            JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch(request)));
            JSONObject structuredContent =
                    response.getJSONObject("result").getJSONObject("structuredContent");
            Assertions.assertTrue(structuredContent.getBoolean("success"));
            Assertions.assertFalse(structuredContent.getJSONArray("data").isEmpty());
            JSONObject loader = structuredContent.getJSONArray("data").getJSONObject(0);
            Assertions.assertNotNull(loader.getString("classLoaderHash"));
            Assertions.assertNotNull(loader.getString("classLoaderName"));
            Assertions.assertTrue(loader.getInteger("classCount") > 0);
            Assertions.assertTrue(loader.getInteger("modifiableClassCount") >= 0);
        } finally {
            Global.instrumentation = previous;
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void kotlinExecRunsPackagedFileWithHelper() throws Exception {
        String request = "{\"jsonrpc\":\"2.0\",\"id\":\"kt\",\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"exec\",\"arguments\":{"
                + "\"engine\":\"kotlin\",\"libraries\":{\"tenant\":\"package util\\nobject tenant { fun <T> run(f: () -> T) = f() }\","
                + "\"other\":\"package util\\nfun exec() = 0\\nfun value() = 42\"},"
                + "\"body\":\"package demo\\nimport util.*\\nfun exec() = tenant.run { value() }\"}}}";
        JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch(request)));
        JSONObject content = response.getJSONObject("result").getJSONObject("structuredContent");
        Assertions.assertEquals("42", content.getString("data"), content.toString());
    }

    @Test
    @EnabledIfSystemProperty(named = "swapper.test.kotlin", matches = "true")
    void kotlinExecRequiresTopLevelNoArgEntry() {
        IllegalArgumentException failure = Assertions.assertThrows(IllegalArgumentException.class,
                () -> w.core.KotlinExec.execute("fun exec(arg: Int) = arg", getClass().getClassLoader()));
        Assertions.assertTrue(failure.getMessage().contains("fun exec()"));
    }

    @Test
    public void evalShouldRejectUnknownClassLoaderHash() throws Exception {
        Instrumentation previous = Global.instrumentation;
        Global.instrumentation = ByteBuddyAgent.install();
        try {
            String request = "{\"jsonrpc\":\"2.0\",\"id\":\"eval-loader\",\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"eval\",\"arguments\":{"
                    + "\"classLoaderHash\":\"not-a-loader\",\"body\":\"1 + 1\"}}}";
            JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch(request)));
            JSONObject structuredContent =
                    response.getJSONObject("result").getJSONObject("structuredContent");

            Assertions.assertFalse(structuredContent.getBoolean("success"));
            Assertions.assertTrue(structuredContent.getString("message")
                    .contains("No ClassLoader for classLoaderHash not-a-loader"));
        } finally {
            Global.instrumentation = previous;
        }
    }

    @Test
    public void readLogsShouldWaitForFutureMatchingLogs() throws Exception {
        String traceId = "read-log-wait-test-" + System.nanoTime();
        long since = System.currentTimeMillis();
        Thread writer = new Thread(() -> {
            try {
                Thread.sleep(100);
                RequestUtils.initRequestCtx(traceId);
                Global.info("future read logs test message");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                RequestUtils.clearRequestCtx();
            }
        });
        writer.start();

        String request = "{\"jsonrpc\":\"2.0\",\"id\":\"reader\",\"method\":\"tools/call\",\"params\":{\"name\":\"read_logs\",\"arguments\":{\"logId\":\""
                + traceId + "\",\"since\":" + since + ",\"timeoutMs\":1000,\"maxLines\":10}}}";
        JSONObject response = JSON.parseObject(globalJson(dispatcher.dispatch(request)));
        writer.join();

        JSONArray logs = response.getJSONObject("result").getJSONObject("structuredContent").getJSONArray("data");
        Assertions.assertFalse(logs.isEmpty());
        Assertions.assertEquals("future read logs test message", logs.getJSONObject(0).getString("content"));
    }

    private JSONObject findTool(JSONArray tools, String name) {
        for (Object tool : tools) {
            JSONObject jsonObject = (JSONObject) tool;
            if (name.equals(jsonObject.getString("name"))) {
                return jsonObject;
            }
        }
        return null;
    }

    private String globalJson(Object obj) {
        return w.Global.toJson(obj);
    }

    private interface TestParent {
    }

    private static class TestChild implements TestParent {
    }
}
