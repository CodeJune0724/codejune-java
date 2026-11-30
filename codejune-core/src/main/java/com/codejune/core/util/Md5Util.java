package com.codejune.core.util;

import com.codejune.core.BaseException;
import java.io.File;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.MessageDigest;

/**
 * Md5Util
 *
 * @author ZJ
 * */
public final class Md5Util {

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
            byte[] data = Files.readAllBytes(Paths.get(file.getAbsolutePath()));
            byte[] hash = MessageDigest.getInstance("MD5").digest(data);
            StringBuilder checksum = new StringBuilder(new BigInteger(1, hash).toString(16));
            while (checksum.length() < 32) {
                checksum.insert(0, "0");
            }
            return checksum.toString();
        } catch (Exception e) {
            throw new BaseException(e);
        }
    }

}