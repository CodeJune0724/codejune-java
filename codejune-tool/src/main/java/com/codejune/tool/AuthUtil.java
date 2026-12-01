package com.codejune.tool;

import com.codejune.Http;
import com.codejune.Json;
import com.codejune.core.BaseException;
import com.codejune.core.util.ArrayUtil;
import com.codejune.core.util.MapUtil;
import com.codejune.core.util.ShellUtil;
import com.codejune.core.util.StringUtil;
import com.codejune.http.ContentType;
import com.codejune.http.HttpRequest;
import com.codejune.http.HttpResponse;
import com.codejune.http.Type;
import com.codejune.system.OSType;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.*;

/**
 * AuthUtil
 *
 * @author ZJ
 * */
public final class AuthUtil {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final int HEADER_SIZE = Long.BYTES;

    public static final String KEY = "gm8fFZrpxPse2Ip33qSHw7dTiGL8qQ";

    public static void a5987(String cdKey, String sign, String index, String version, Map<String, Object> deviceInfo) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("cdKey", cdKey);
        request.put("sign", sign);
        request.put("index", index);
        request.put("version", version);
        request.put("operType", "START");
        request.put("deviceInfo", deviceInfo);
        request.put("currentTimeMillis", System.currentTimeMillis());

        String responseBody = null;
        try {
            HttpRequest httpRequest = new HttpRequest("https://jskp.zj0724.com/api/base/activation/261201", Type.POST);
            httpRequest.setBody(AuthUtil.encrypt(Json.toString(request), AuthUtil.KEY));
            httpRequest.setContentType(ContentType.TEXT_PLAIN);
            httpRequest.setSPKIPinning(ArrayUtil.asList("YclYUKAJPv5TA8MOAOSro0CIBqC1hmcKeFutf4NTh4U="));
            HttpResponse<String> httpResponse = new Http(httpRequest).send();
            if (!httpResponse.isFlag()) {
                throw new BaseException(httpResponse.getCode());
            }
            responseBody = httpResponse.getBody();
        } catch (Exception e) {
            System.exit(0);
        }

        String decode = AuthUtil.decrypt(responseBody, AuthUtil.KEY);

        Map<?, ?> responseBodyMap = Json.parse(decode, Map.class);
        Object result = MapUtil.get(responseBodyMap, "result", Object.class);
        if (!(result instanceof Boolean b && b)) {
            System.exit(0);
        }
    }

    /**
     * 获取设备id
     *
     * @return 设备id
     * */
    public static String getId() {
        String result;
        OSType currentOSType = OSType.getCurrentOSType();
        if (currentOSType == OSType.WINDOWS_11) {
            result = ShellUtil.fastCommand("powershell -Command \"(Get-CimInstance -ClassName Win32_ComputerSystemProduct).UUID\"");
        } else {
            result = ShellUtil.fastCommand("wmic csproduct get uuid");
        }
        if (StringUtil.isEmpty(result)) {
            throw new BaseException("设备标识获取失败");
        }
        result = result.replace("UUID", "").replace("\n", "").trim();
        String vMwareUUID = getVMwareUUID();
        if (!StringUtil.isEmpty(vMwareUUID)) {
            result = result + "|" + vMwareUUID;
        }
        if (StringUtil.isEmpty(result)) {
            throw new BaseException("设备标识获取失败");
        }
        return result;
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

}