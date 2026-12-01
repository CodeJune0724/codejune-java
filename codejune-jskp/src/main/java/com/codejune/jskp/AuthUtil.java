package com.codejune.jskp;

import com.codejune.core.BaseException;
import com.codejune.core.util.ArrayUtil;
import com.codejune.core.util.ShellUtil;
import com.codejune.core.util.StringUtil;
import com.codejune.system.OSType;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * AuthUtil
 *
 * @author ZJ
 * */
public final class AuthUtil {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final int HEADER_SIZE = Long.BYTES;

    public static final String KEY = "gm8fFZrpxPse2Ip33qSHw7dTiGL8qQ";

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