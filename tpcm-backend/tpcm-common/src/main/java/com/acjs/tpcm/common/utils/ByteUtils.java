package com.acjs.tpcm.common.utils;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.zip.CRC32;

/**
 * 二进制字节数组与硬件/网络协议编解码工具类（纯 JDK 实现，零三方依赖）
 * <p>
 * 面向 Netty 自定义二进制帧、物联网/工控串口协议、文件头魔数解析等高频场景，提供：
 * <ol>
 *     <li><b>大端（Big-Endian / 网络字节序）与小端（Little-Endian / 嵌入式字节序）数值编解码</b>：
 *         覆盖 {@code short / int / long / float / double} 及按偏移量安全读写；</li>
 *     <li><b>无符号数值读取</b>：解决 Java 无无符号类型的痛点（{@code UInt8 / UInt16 / UInt32}）；</li>
 *     <li><b>字节数组常用操作</b>：拼接 {@code concat}、切片 {@code slice}、帧头魔数查找 {@code indexOf}、
 *         前缀判断 {@code startsWith}、前后补齐 {@code padLeft / padRight} 与顺序翻转 {@code reverse}；</li>
 *     <li><b>工业与硬件通信常用校验算法</b>：CRC-16/Modbus、IEEE CRC-32、BCC 异或校验、Sum8/Sum16 累加和；</li>
 *     <li><b>抓包友好十六进制格式化与容错解析</b>：{@code toHexSpaced}（如 {@code "AA 55 01 FF"}）与 {@code fromHex}。</li>
 * </ol>
 * </p>
 */
public final class ByteUtils {

    private static final HexFormat HEX_UPPER = HexFormat.of().withUpperCase();
    private static final HexFormat HEX_SPACED = HexFormat.ofDelimiter(" ").withUpperCase();

    private ByteUtils() {
    }

    // ========================================================================
    // 一、 大端（BE）与小端（LE）基本类型编解码（全部带严格边界校验）
    // ========================================================================

    /** 将 short 按大端序编码为 2 字节数组 */
    public static byte[] shortToBytesBE(short value) {
        return ByteBuffer.allocate(2).order(ByteOrder.BIG_ENDIAN).putShort(value).array();
    }

    /** 将 short 按小端序编码为 2 字节数组 */
    public static byte[] shortToBytesLE(short value) {
        return ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value).array();
    }

    /** 从指定偏移量按大端序读取有符号 short（占用 2 字节） */
    public static short readShortBE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 2);
        return ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.BIG_ENDIAN).getShort();
    }

    /** 从指定偏移量按小端序读取有符号 short（占用 2 字节） */
    public static short readShortLE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 2);
        return ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).getShort();
    }

    /** 将 int 按大端序编码为 4 字节数组 */
    public static byte[] intToBytesBE(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(value).array();
    }

    /** 将 int 按小端序编码为 4 字节数组 */
    public static byte[] intToBytesLE(int value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array();
    }

    /** 从指定偏移量按大端序读取有符号 int（占用 4 字节） */
    public static int readIntBE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 4);
        return ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.BIG_ENDIAN).getInt();
    }

    /** 从指定偏移量按小端序读取有符号 int（占用 4 字节） */
    public static int readIntLE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 4);
        return ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    /** 将 long 按大端序编码为 8 字节数组 */
    public static byte[] longToBytesBE(long value) {
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(value).array();
    }

    /** 将 long 按小端序编码为 8 字节数组 */
    public static byte[] longToBytesLE(long value) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array();
    }

    /** 从指定偏移量按大端序读取有符号 long（占用 8 字节） */
    public static long readLongBE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 8);
        return ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.BIG_ENDIAN).getLong();
    }

    /** 从指定偏移量按小端序读取有符号 long（占用 8 字节） */
    public static long readLongLE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 8);
        return ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
    }

    /** 将 float 按大端序（IEEE 754）编码为 4 字节数组 */
    public static byte[] floatToBytesBE(float value) {
        return ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putFloat(value).array();
    }

    /** 将 float 按小端序（IEEE 754）编码为 4 字节数组 */
    public static byte[] floatToBytesLE(float value) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array();
    }

    /** 从指定偏移量按大端序读取 float（占用 4 字节） */
    public static float readFloatBE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 4);
        return ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.BIG_ENDIAN).getFloat();
    }

    /** 从指定偏移量按小端序读取 float（占用 4 字节） */
    public static float readFloatLE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 4);
        return ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).getFloat();
    }

    /** 将 double 按大端序（IEEE 754）编码为 8 字节数组 */
    public static byte[] doubleToBytesBE(double value) {
        return ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(value).array();
    }

    /** 将 double 按小端序（IEEE 754）编码为 8 字节数组 */
    public static byte[] doubleToBytesLE(double value) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(value).array();
    }

    /** 从指定偏移量按大端序读取 double（占用 8 字节） */
    public static double readDoubleBE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 8);
        return ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.BIG_ENDIAN).getDouble();
    }

    /** 从指定偏移量按小端序读取 double（占用 8 字节） */
    public static double readDoubleLE(byte[] bytes, int offset) {
        checkBounds(bytes, offset, 8);
        return ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN).getDouble();
    }

    // ========================================================================
    // 二、 无符号整数读取（解决 Java 无 unsigned 类型痛点）
    // ========================================================================

    /** 将单字节按无符号转为 0~255 */
    public static int toUnsignedByte(byte b) {
        return b & 0xFF;
    }

    /** 按大端序读取无符号 16 位整数（0~65535） */
    public static int readUInt16BE(byte[] bytes, int offset) {
        return readShortBE(bytes, offset) & 0xFFFF;
    }

    /** 按小端序读取无符号 16 位整数（0~65535） */
    public static int readUInt16LE(byte[] bytes, int offset) {
        return readShortLE(bytes, offset) & 0xFFFF;
    }

    /** 按大端序读取无符号 32 位整数（0~4294967295） */
    public static long readUInt32BE(byte[] bytes, int offset) {
        return Integer.toUnsignedLong(readIntBE(bytes, offset));
    }

    /** 按小端序读取无符号 32 位整数（0~4294967295） */
    public static long readUInt32LE(byte[] bytes, int offset) {
        return Integer.toUnsignedLong(readIntLE(bytes, offset));
    }

    // ========================================================================
    // 三、 字节数组拼接、切片、魔数查找、补齐与翻转
    // ========================================================================

    /** 按顺序拼接多个字节数组（自动忽略 null 与空数组） */
    public static byte[] concat(byte[]... arrays) {
        if (arrays == null || arrays.length == 0) {
            return new byte[0];
        }
        int totalLen = 0;
        for (byte[] arr : arrays) {
            if (arr != null) {
                totalLen += arr.length;
            }
        }
        byte[] result = new byte[totalLen];
        int pos = 0;
        for (byte[] arr : arrays) {
            if (arr != null && arr.length > 0) {
                System.arraycopy(arr, 0, result, pos, arr.length);
                pos += arr.length;
            }
        }
        return result;
    }

    /** 安全截取子字节数组（越界自动收敛至合法区间，防整数溢出且不抛异常） */
    public static byte[] slice(byte[] bytes, int offset, int length) {
        if (bytes == null || bytes.length == 0 || length <= 0 || offset >= bytes.length) {
            return new byte[0];
        }
        int safeStart = Math.max(0, offset);
        int actualLength = Math.min(length, bytes.length - safeStart);
        return Arrays.copyOfRange(bytes, safeStart, safeStart + actualLength);
    }

    /** 查找子字节序列（如协议帧头 0xAA 0x55）首次出现的下标，未命中返回 -1 */
    public static int indexOf(byte[] source, byte[] pattern) {
        return indexOf(source, pattern, 0);
    }

    /** 从指定起始下标查找子字节序列首次出现的位置，未命中返回 -1 */
    public static int indexOf(byte[] source, byte[] pattern, int fromIndex) {
        if (source == null || pattern == null || pattern.length == 0 || source.length < pattern.length) {
            return -1;
        }
        int start = Math.max(0, fromIndex);
        int max = source.length - pattern.length;
        for (int i = start; i <= max; i++) {
            boolean matched = true;
            for (int j = 0; j < pattern.length; j++) {
                if (source[i + j] != pattern[j]) {
                    matched = false;
                    break;
                }
            }
            if (matched) {
                return i;
            }
        }
        return -1;
    }

    /** 判断字节数组是否以指定前缀开头 */
    public static boolean startsWith(byte[] source, byte[] prefix) {
        if (source == null || prefix == null || source.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (source[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    /** 左侧补齐至目标长度（原长度已 >= targetLength 时返回副本） */
    public static byte[] padLeft(byte[] bytes, int targetLength, byte padByte) {
        byte[] src = (bytes == null) ? new byte[0] : bytes;
        if (src.length >= targetLength) {
            return Arrays.copyOf(src, src.length);
        }
        byte[] out = new byte[targetLength];
        int padCount = targetLength - src.length;
        Arrays.fill(out, 0, padCount, padByte);
        System.arraycopy(src, 0, out, padCount, src.length);
        return out;
    }

    /** 右侧补齐至目标长度（原长度已 >= targetLength 时返回副本） */
    public static byte[] padRight(byte[] bytes, int targetLength, byte padByte) {
        byte[] src = (bytes == null) ? new byte[0] : bytes;
        if (src.length >= targetLength) {
            return Arrays.copyOf(src, src.length);
        }
        byte[] out = new byte[targetLength];
        System.arraycopy(src, 0, out, 0, src.length);
        Arrays.fill(out, src.length, targetLength, padByte);
        return out;
    }

    /** 返回字节顺序翻转后的新数组（不修改原数组） */
    public static byte[] reverse(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new byte[0];
        }
        byte[] out = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            out[i] = bytes[bytes.length - 1 - i];
        }
        return out;
    }

    // ========================================================================
    // 四、 硬件/物联网通信协议常用校验算法（CRC-16/Modbus、CRC-32、BCC、累加和）
    // ========================================================================

    /**
     * 计算标准 CRC-16 / Modbus 校验值（多项式 0xA001，初值 0xFFFF，返回 0x0000~0xFFFF）
     */
    public static int crc16Modbus(byte[] data) {
        if (data == null || data.length == 0) {
            return 0xFFFF;
        }
        return crc16Modbus(data, 0, data.length);
    }

    /** 计算指定区间内的标准 CRC-16 / Modbus 校验值（返回 0x0000~0xFFFF） */
    public static int crc16Modbus(byte[] data, int offset, int length) {
        checkBounds(data, offset, length);
        int crc = 0xFFFF;
        for (int i = offset; i < offset + length; i++) {
            crc ^= (data[i] & 0xFF);
            for (int bit = 0; bit < 8; bit++) {
                if ((crc & 0x0001) != 0) {
                    crc = (crc >>> 1) ^ 0xA001;
                } else {
                    crc = crc >>> 1;
                }
            }
        }
        return crc & 0xFFFF;
    }

    /**
     * 计算 Modbus RTU 标准 2 字节校验码（低字节在前，可直接追加到报文尾部）
     */
    public static byte[] crc16ModbusBytesLE(byte[] data) {
        int crc = crc16Modbus(data);
        return new byte[]{(byte) (crc & 0xFF), (byte) ((crc >>> 8) & 0xFF)};
    }

    /**
     * 计算标准 IEEE 802.3 CRC-32 校验值（返回无符号 32 位长整型）
     */
    public static long crc32(byte[] data) {
        if (data == null || data.length == 0) {
            return 0L;
        }
        CRC32 crc32 = new CRC32();
        crc32.update(data);
        return crc32.getValue();
    }

    /**
     * 计算 BCC 异或校验字节（常见于串口、门禁、车载终端协议）
     */
    public static byte bcc(byte[] data) {
        if (data == null || data.length == 0) {
            return 0;
        }
        return bcc(data, 0, data.length);
    }

    /** 计算指定区间内的 BCC 异或校验字节 */
    public static byte bcc(byte[] data, int offset, int length) {
        checkBounds(data, offset, length);
        int xor = 0;
        for (int i = offset; i < offset + length; i++) {
            xor ^= (data[i] & 0xFF);
        }
        return (byte) (xor & 0xFF);
    }

    /** 计算 8 位累加和校验（Sum mod 256） */
    public static int checksum8(byte[] data) {
        if (data == null || data.length == 0) {
            return 0;
        }
        int sum = 0;
        for (byte b : data) {
            sum += (b & 0xFF);
        }
        return sum & 0xFF;
    }

    /** 计算 16 位累加和校验（Sum mod 65536） */
    public static int checksum16(byte[] data) {
        if (data == null || data.length == 0) {
            return 0;
        }
        int sum = 0;
        for (byte b : data) {
            sum += (b & 0xFF);
        }
        return sum & 0xFFFF;
    }

    // ========================================================================
    // 五、 抓包友好十六进制转换与容错解析
    // ========================================================================

    /** 转为紧凑大写十六进制字符串（如 {@code "AA5501FF"}） */
    public static String toHex(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        return HEX_UPPER.formatHex(bytes);
    }

    /** 转为带空格分隔的大写十六进制抓包视图（如 {@code "AA 55 01 FF"}） */
    public static String toHexSpaced(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        return HEX_SPACED.formatHex(bytes);
    }

    /**
     * 容错解析十六进制字符串为字节数组（自动忽略空白、冒号、连字符及 {@code 0x} 前缀）
     */
    public static byte[] fromHex(String hex) {
        if (hex == null || hex.isBlank()) {
            return new byte[0];
        }
        String cleaned = hex.replaceAll("(?i)0x", "").replaceAll("[\\s:-]", "");
        if (cleaned.length() % 2 != 0) {
            throw new IllegalArgumentException("十六进制字符串长度必须为偶数: " + hex);
        }
        return HEX_UPPER.parseHex(cleaned);
    }

    private static void checkBounds(byte[] bytes, int offset, int length) {
        if (bytes == null) {
            throw new IllegalArgumentException("字节数组不能为空");
        }
        if (offset < 0 || length < 0 || offset > bytes.length - length) {
            throw new IndexOutOfBoundsException(
                    "字节数组越界: length=" + bytes.length + ", offset=" + offset + ", need=" + length);
        }
    }

    /**
     * 离线协议封包/解包演示示例（可直接运行）
     */
    public static void main(String[] args) {
        // 构造一帧自定义二进制报文：[帧头 AA 55] + [大端长度 2B] + [载荷: 小端温度值] + [CRC16-Modbus 2B]
        byte[] header = fromHex("AA 55");
        byte[] payload = intToBytesLE(2650); // 26.50℃
        byte[] body = concat(header, shortToBytesBE((short) payload.length), payload);
        byte[] frame = concat(body, crc16ModbusBytesLE(body));

        System.out.println("完整报文帧  : " + toHexSpaced(frame));
        System.out.println("帧头偏移位置: " + indexOf(frame, header));
        System.out.println("解析载荷长度: " + readUInt16BE(frame, 2));
        System.out.println("解析温度原值: " + readIntLE(frame, 4));
        System.out.printf("CRC16-Modbus: 0x%04X%n", crc16Modbus(body));
    }
}
