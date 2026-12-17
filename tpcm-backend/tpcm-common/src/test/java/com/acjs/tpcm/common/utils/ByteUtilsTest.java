package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ByteUtils} 单元测试（大端/小端编解码、无符号读取、字节数组操作、CRC-16/Modbus、CRC-32、BCC 与抓包十六进制）
 */
class ByteUtilsTest {

    @Test
    void shouldEncodeAndDecodeBigEndianAndLittleEndianValues() {
        byte[] sBE = ByteUtils.shortToBytesBE((short) 0x1234);
        assertArrayEquals(new byte[]{0x12, 0x34}, sBE);
        assertEquals((short) 0x1234, ByteUtils.readShortBE(sBE, 0));

        byte[] sLE = ByteUtils.shortToBytesLE((short) 0x1234);
        assertArrayEquals(new byte[]{0x34, 0x12}, sLE);
        assertEquals((short) 0x1234, ByteUtils.readShortLE(sLE, 0));

        byte[] iBE = ByteUtils.intToBytesBE(0x01020304);
        assertArrayEquals(new byte[]{0x01, 0x02, 0x03, 0x04}, iBE);
        assertEquals(0x01020304, ByteUtils.readIntBE(iBE, 0));

        byte[] iLE = ByteUtils.intToBytesLE(0x01020304);
        assertArrayEquals(new byte[]{0x04, 0x03, 0x02, 0x01}, iLE);
        assertEquals(0x01020304, ByteUtils.readIntLE(iLE, 0));

        long sampleLong = 0x0102030405060708L;
        assertEquals(sampleLong, ByteUtils.readLongBE(ByteUtils.longToBytesBE(sampleLong), 0));
        assertEquals(sampleLong, ByteUtils.readLongLE(ByteUtils.longToBytesLE(sampleLong), 0));

        assertEquals(36.75f, ByteUtils.readFloatBE(ByteUtils.floatToBytesBE(36.75f), 0), 0.0001f);
        assertEquals(36.75f, ByteUtils.readFloatLE(ByteUtils.floatToBytesLE(36.75f), 0), 0.0001f);
        assertEquals(123.456789d, ByteUtils.readDoubleBE(ByteUtils.doubleToBytesBE(123.456789d), 0), 0.000001d);
        assertEquals(123.456789d, ByteUtils.readDoubleLE(ByteUtils.doubleToBytesLE(123.456789d), 0), 0.000001d);

        // 无符号读取边界
        assertEquals(255, ByteUtils.toUnsignedByte((byte) 0xFF));
        assertEquals(65535, ByteUtils.readUInt16BE(new byte[]{(byte) 0xFF, (byte) 0xFF}, 0));
        assertEquals(4294967295L, ByteUtils.readUInt32BE(new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> ByteUtils.readIntBE(new byte[]{1, 2}, 0));
    }

    @Test
    void shouldHandleArrayOpsAndStandardProtocolChecksums() {
        byte[] frame = ByteUtils.concat(ByteUtils.fromHex("00 AA 55"), new byte[]{0x01, 0x02});
        assertEquals(1, ByteUtils.indexOf(frame, ByteUtils.fromHex("AA 55")));
        assertTrue(ByteUtils.startsWith(ByteUtils.slice(frame, 1, 4), ByteUtils.fromHex("AA 55")));
        assertArrayEquals(new byte[]{0x00, 0x00, 0x01}, ByteUtils.padLeft(new byte[]{0x01}, 3, (byte) 0x00));
        assertArrayEquals(new byte[]{0x01, 0x00, 0x00}, ByteUtils.padRight(new byte[]{0x01}, 3, (byte) 0x00));
        assertArrayEquals(new byte[]{0x03, 0x02, 0x01}, ByteUtils.reverse(new byte[]{0x01, 0x02, 0x03}));

        // 标准测试向量 "123456789"：CRC-16/Modbus = 0x4B37，IEEE CRC-32 = 0xCBF43926
        byte[] vector = "123456789".getBytes(StandardCharsets.US_ASCII);
        assertEquals(0x4B37, ByteUtils.crc16Modbus(vector));
        assertArrayEquals(new byte[]{0x37, 0x4B}, ByteUtils.crc16ModbusBytesLE(vector));
        assertEquals(0xCBF43926L, ByteUtils.crc32(vector));

        assertEquals((byte) (0xAA ^ 0x55 ^ 0x01), ByteUtils.bcc(ByteUtils.fromHex("AA:55-01")));
        assertEquals(0x00, ByteUtils.checksum8(new byte[]{(byte) 0xFF, 0x01}));
        assertEquals(0x0100, ByteUtils.checksum16(new byte[]{(byte) 0xFF, 0x01}));

        assertEquals("AA 55 01 FF", ByteUtils.toHexSpaced(ByteUtils.fromHex("0xaa 55:01-ff")));
        // 防整数溢出边界校验
        assertThrows(IndexOutOfBoundsException.class, () -> ByteUtils.readIntBE(frame, Integer.MAX_VALUE));
        assertArrayEquals(new byte[]{0x01, 0x02}, ByteUtils.slice(frame, 3, Integer.MAX_VALUE));
    }
}
