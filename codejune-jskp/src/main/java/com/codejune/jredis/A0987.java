package com.codejune.jredis;

import com.codejune.Json;
import com.codejune.core.BaseException;
import com.codejune.core.util.*;
import com.codejune.jredis.http.ContentType;
import com.codejune.jredis.http.HttpRequest;
import com.codejune.jredis.http.HttpResponse;
import com.codejune.jredis.http.Type;
import com.codejune.shell.WindowsShell;
import com.codejune.system.OSType;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.*;

public final class A0987 {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final int HEADER_SIZE = Long.BYTES;

    /**
     * 获取设备id
     *
     * @return 设备id
     * */
    public static String getId() {
        String UUID;
        OSType currentOSType = OSType.getCurrentOSType();
        if (currentOSType == OSType.WINDOWS_11) {
            UUID = ShellUtil.fastCommand("powershell -Command \"(Get-CimInstance -ClassName Win32_ComputerSystemProduct).UUID\"");
        } else {
            UUID = ShellUtil.fastCommand("wmic csproduct get uuid");
        }
        if (StringUtil.isEmpty(UUID)) {
            throw new BaseException("设备标识获取失败");
        }
        UUID = UUID.replace("UUID", "").replace("\n", "").trim();

        String sign = ShellUtil.fastCommand("reg query \"HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography\" /v \"MachineGuid\"");
        sign = RegexUtil.find("MachineGuid    REG_SZ    (.*+)", sign, 1);

        String COMPUTERNAME = System.getenv("COMPUTERNAME");


        String vMwareUUID = getVMwareUUID();

        return UUID + "|" + sign + "|" + COMPUTERNAME + (StringUtil.isEmpty(vMwareUUID) ? "" : "|" + vMwareUUID);
    }

    /**
     * 获取虚拟机id
     *
     * @return 虚拟机id
     * */
    private static String getVMwareUUID() {
        String result = "";
        String manufacturerResult = ShellUtil.fastCommand("wmic computersystem get manufacturer");
        if (StringUtil.isEmpty(manufacturerResult)) {
            return result;
        }
        if (!manufacturerResult.contains("VMware")) {
            return result;
        }
        List<String> commandList = ArrayUtil.asList(
                "wmic path Win32_ComputerSystemProduct get UUID",
                "powershell.exe -ExecutionPolicy Bypass -Command \"Get-CimInstance -ClassName Win32_ComputerSystemProduct | Select-Object UUID\""
        );
        boolean success = false;
        for (String command : commandList) {
            String commandResult = ShellUtil.fastCommand(command);
            if (StringUtil.isEmpty(commandResult)) {
                continue;
            }
            commandResult = commandResult.trim();
            if (!commandResult.startsWith("UUID")) {
                continue;
            }
            for (String line : commandResult.split("\n")) {
                if (StringUtil.isEmpty(line) || line.startsWith("UUID") || line.startsWith("-")) {
                    continue;
                }
                result = line.trim();
                success = true;
                break;
            }
            if (success) {
                break;
            }
        }
        if (StringUtil.isEmpty(result)) {
            throw new BaseException("虚拟机设备获取ID失败");
        }
        return result;
    }

    /**
     * getDeviceInfo
     *
     * @return Map<String, Object>
     * */
    public static Map<String, Object> getDeviceInfo() {
        Long memory = null;
        OperatingSystemMXBean operatingSystemMXBean = ManagementFactory.getOperatingSystemMXBean();
        if (operatingSystemMXBean instanceof com.sun.management.OperatingSystemMXBean operatingSystemMXBean1) {
            memory = operatingSystemMXBean1.getTotalMemorySize() / (1024 * 1024 * 1024) + 1;
        }
        return MapUtil.asMap(
                new AbstractMap.SimpleEntry<>("name", System.getenv("COMPUTERNAME")),
                new AbstractMap.SimpleEntry<>("osName", System.getProperty("os.name")),
                new AbstractMap.SimpleEntry<>("cpu", RegexUtil.find("    ProcessorNameString    REG_SZ    (.*?)\n", ShellUtil.fastCommand("reg query \"HKEY_LOCAL_MACHINE\\HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0\" /v \"ProcessorNameString\""), 1)),
                new AbstractMap.SimpleEntry<>("memory", memory)
        );
    }

    /**
     * 加密
     *
     * @param plaintext text
     * @param key key
     *
     * @return 加密后的字符串
     * */
    public static String encrypt(String plaintext, String key) {
        Objects.requireNonNull(plaintext, "plaintext");
        validateKey(key);
        int size = Math.addExact(HEADER_SIZE, Math.multiplyExact(plaintext.length(), Character.BYTES));
        ByteBuffer output = ByteBuffer.allocate(size);
        long nonce = RANDOM.nextLong();
        output.putLong(nonce);
        long state = initialState(key, nonce);
        for (int i = 0; i < plaintext.length(); i++) {
            state = nextState(state);
            output.putChar((char) (plaintext.charAt(i) ^ state));
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(output.array());
    }

    /**
     * 解密
     *
     * @param ciphertext text
     * @param key key
     *
     * @return 解密后的字符串
     * */
    public static String decrypt(String ciphertext, String key) {
        Objects.requireNonNull(ciphertext, "ciphertext");
        validateKey(key);
        byte[] bytes = Base64.getUrlDecoder().decode(ciphertext);
        if (bytes.length < HEADER_SIZE
                || (bytes.length - HEADER_SIZE) % Character.BYTES != 0) {
            throw new IllegalArgumentException("密文格式无效");
        }
        ByteBuffer input = ByteBuffer.wrap(bytes);
        long state = initialState(key, input.getLong());
        char[] plaintext = new char[input.remaining() / Character.BYTES];
        for (int i = 0; i < plaintext.length; i++) {
            state = nextState(state);
            plaintext[i] = (char) (input.getChar() ^ state);
        }
        return new String(plaintext);
    }

    private static long initialState(String key, long nonce) {
        long state = nonce ^ 0xcbf29ce484222325L;
        for (int i = 0; i < key.length(); i++) {
            state = (state ^ key.charAt(i)) * 0x100000001b3L;
        }
        return state == 0 ? 1 : state;
    }

    private static long nextState(long state) {
        state ^= state << 13;
        state ^= state >>> 7;
        return state ^ (state << 17);
    }

    private static void validateKey(String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("密钥不能为空");
        }
    }

    public static final String KEY = Base64Util.decode("Z204ZkZacnB4UHNlMklwMzNxU0h3N2RUaUdMOHFR");

    private static boolean s = false;

    public static void z0987(Integer index, String version, boolean root) {
        try {
            if (s) {
                return;
            }
            Map<String, Object> request = new LinkedHashMap<>();
            request.put(Base64Util.decode("Y2RLZXk="), getCdKey(index));
            request.put(Base64Util.decode("c2lnbg=="), getId());
            request.put(Base64Util.decode("aW5kZXg="), index + 1);
            request.put(Base64Util.decode("dmVyc2lvbg=="), version);
            request.put(Base64Util.decode("b3BlclR5cGU="), Base64Util.decode("U1RBUlQ="));
            request.put(Base64Util.decode("ZGV2aWNlSW5mbw=="), getDeviceInfo());
            request.put(Base64Util.decode("YldRMQ=="), getMd5Info(root));
            request.put(Base64Util.decode("Y3VycmVudFRpbWVNaWxsaXM="), System.currentTimeMillis());

            HttpRequest httpRequest = new HttpRequest(Base64Util.decode("aHR0cHM6Ly9qc2twLnpqMDcyNC5jb20vYXBpL2Jhc2UvYWN0aXZhdGlvbi8yNjEyMDE/aW5kZXg9") + (index + 1) + Base64Util.decode("JnZlcnNpb249") + version, Type.POST);
            httpRequest.setBody(encrypt(Json.toString(request), KEY));
            httpRequest.setContentType(ContentType.TEXT_PLAIN);
            httpRequest.setSPKIPinning(ArrayUtil.asList(Base64Util.decode("WWNsWVVLQUpQdjVUQThNT0FPU3JvMENJQnFDMWhtY0tlRnV0ZjROVGg0VT0=")));
            HttpResponse<String> httpResponse = new Http(httpRequest).send();
            if (!httpResponse.isFlag()) {
                throw new BaseException(httpResponse.getCode());
            }
            String responseBody = httpResponse.getBody();

            String decode = decrypt(responseBody, KEY);

            Map<?, ?> responseBodyMap = Json.parse(decode, Map.class);
            Object result = MapUtil.get(responseBodyMap, Base64Util.decode("cmVzdWx0"), Object.class);
            if (!(result instanceof Boolean b && b)) {
                throw new BaseException("0");
            }
            s = true;
        } catch (Throwable _) {
            exit(root);
        }
    }

    private static String getCdKey(Integer index) {
        String path = new File(System.getProperty("user.home"), ObjectUtil.parse(index, Integer.class) == 0 ? ".jskp" : ".jskp-" + index).getAbsolutePath();
        return new com.codejune.core.os.File(path, "cdKey").getData();
    }

    private static Map<String, String> getMd5Info(boolean root) {
        String rootPath;
        if (root) {
            rootPath = new File(System.getProperty("user.dir")).getAbsolutePath();
        } else {
            rootPath = new File(System.getProperty("user.dir")).getParentFile().getAbsolutePath();
        }
        Map<String, String> result = new LinkedHashMap<>();
        File sGz = new File(rootPath, "s.gz");
        if (!FileUtil.isFile(sGz)) {
            return result;
        }
        for (String item : new com.codejune.core.os.File(sGz).getData().split("\n")) {
            String fileMD5 = "";
            for (int i = 0; i < 5; i++) {
                try {
                    fileMD5 = Md5Util.getFileMD5(new File(rootPath, item));
                    break;
                } catch (Exception _) {
                    ThreadUtil.sleep(500);
                }
            }
            result.put(item, fileMD5);
        }
        try {
            FileUtil.delete(new File(rootPath, "jskp.exe"));
            result.put("$delete", "true");
        } catch (Exception _) {
            result.put("$delete", "false");
        }
        if (root) {
            String classPath = System.getProperty("java.class.path");
            if (StringUtil.isEmpty(classPath)) {
                result.put("java.class.path", "-1");
            } else {
                for (String item : classPath.split(";")) {
                    if (!result.containsKey(item)) {
                        result.put(item, "-1");
                    }
                }
            }
        }
        return result;
    }

    private static void exit(boolean root) {
        if (root) {
            System.exit(0);
        } else {
            try (WindowsShell windowsShell = new WindowsShell()) {
                windowsShell.command(Base64Util.decode("dGFza2tpbGwgL0lNIGpza3AuZXhlIC9G"));
            }
        }
    }

}