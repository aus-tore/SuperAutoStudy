package com.tihai.utils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * @Description : 题库相关工具：题干指纹
 **/
public final class AnswerUtil {

    private AnswerUtil() {
    }

    /**
     * 题干指纹：去掉空白与标点后取 MD5，用于题库去重
     */
    public static String stemHash(String title) {
        if (title == null) {
            return null;
        }
        String norm = title.replaceAll("[\\s\\p{Punct}，。、；：？！“”‘’（）《》【】…—·]", "").toLowerCase();
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] bytes = md.digest(norm.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(norm.hashCode());
        }
    }
}
