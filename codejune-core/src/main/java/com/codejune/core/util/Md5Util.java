package com.codejune.core.util;

import com.codejune.core.BaseException;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;

/**
 * Md5Util
 *
 * @author ZJ
 * */
public final class Md5Util {

    private static final String HEX = "0123456789abcdef";

    /**
     * 加密
     *
     * @param data data
     *
     * @return md5
     * */
    public static String encode(String data) {
        if (data == null) {
            return null;
        }
        MessageDigest messageDigest;
        try {
            messageDigest = MessageDigest.getInstance("MD5");
        }catch (Exception e) {
            throw new BaseException(e);
        }
        StringBuilder stringBuffer = new StringBuilder();
        for (byte item : messageDigest.digest(data.getBytes())) {
            stringBuffer.append(String.format("%02x", item));
        }
        return stringBuffer.toString();
    }

    /**
     * 获取文件的MD5
     *
     * @param file file
     *
     * @return MD5
     * */
    public static String getFileMD5(File file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            try (InputStream in = Files.newInputStream(file.toPath())) {
                byte[] buffer = new byte[64 * 1024];
                int bytesRead;
                while ((bytesRead = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            byte[] hash = digest.digest();
            char[] result = new char[hash.length * 2];
            for (int i = 0; i < hash.length; i++) {
                int value = hash[i] & 0xff;
                result[i * 2] = HEX.charAt(value >>> 4);
                result[i * 2 + 1] = HEX.charAt(value & 0x0f);
            }
            return new String(result);
        } catch (Exception e) {
            throw new BaseException(e);
        }
    }

}