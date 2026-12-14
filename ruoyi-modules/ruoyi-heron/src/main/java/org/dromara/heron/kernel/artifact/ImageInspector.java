package org.dromara.heron.kernel.artifact;

import org.dromara.heron.domain.HeronBusinessException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * 图像事实探测：完整解码 PNG/JPEG，校验容器完整性与尺寸，计算 dHash。
 *
 * <p>两条线共用：视频素材入库与图文配图组装都只信解码结果，不信远端声明的 MIME 或尺寸。
 * 纯函数、无 IO 写入，失败抛 {@link HeronBusinessException}（错误码沿用 {@code media_asset_*}）。
 */
public final class ImageInspector {

    private static final long MAX_PIXELS = 40_000_000L;
    private static final int MAX_DIMENSION = 20_000;

    private ImageInspector() {
    }

    /**
     * 完整解码并校验一张图。
     *
     * @param bytes 图像字节
     * @return 解码后的图像事实
     * @throws HeronBusinessException 400：不是图像、格式不支持、尺寸越界、容器截断或像素无法完整解码
     */
    public static ImageInfo inspect(byte[] bytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                throw new HeronBusinessException(400, "media_asset_image_invalid", "素材不是可读取的图像");
            }
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new HeronBusinessException(400, "media_asset_image_invalid", "素材不是可读取的图像");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                String format = reader.getFormatName().toUpperCase(Locale.ROOT);
                if (!"PNG".equals(format) && !"JPEG".equals(format)) {
                    throw new HeronBusinessException(400, "media_asset_format_unsupported", "素材只支持 PNG/JPEG 图像");
                }
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION
                    || (long) width * height > MAX_PIXELS) {
                    throw new HeronBusinessException(400, "media_asset_dimensions_invalid", "素材尺寸超出允许范围");
                }
                validateContainer(bytes, format);
                BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(bytes));
                if (decoded == null || decoded.getWidth() != width || decoded.getHeight() != height) {
                    throw new HeronBusinessException(400, "media_asset_image_invalid", "素材首帧像素无法完整解码或尺寸不符");
                }
                long differenceHash = differenceHash(decoded);
                decoded.flush();
                String mediaType = "PNG".equals(format) ? "image/png" : "image/jpeg";
                return new ImageInfo(format, mediaType, width, height, differenceHash);
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new HeronBusinessException(400, "media_asset_image_invalid", "素材图像无法解析", e);
        }
    }

    /** ImageIO 会容忍缺失的 PNG IEND/JPEG EOI；入库前补齐容器完整性检查。 */
    private static void validateContainer(byte[] bytes, String format) {
        if ("JPEG".equals(format)) {
            if (bytes.length < 4 || (bytes[bytes.length - 2] & 0xff) != 0xff || (bytes[bytes.length - 1] & 0xff) != 0xd9) {
                throw new HeronBusinessException(400, "media_asset_image_invalid", "JPEG 文件截断或缺少结束标记");
            }
            return;
        }
        int offset = 8;
        boolean sawHeader = false;
        boolean sawEnd = false;
        while (offset < bytes.length) {
            if (offset + 12 > bytes.length) {
                throw new HeronBusinessException(400, "media_asset_image_invalid", "PNG 块被截断");
            }
            int length = Byte.toUnsignedInt(bytes[offset]) << 24 | Byte.toUnsignedInt(bytes[offset + 1]) << 16
                | Byte.toUnsignedInt(bytes[offset + 2]) << 8 | Byte.toUnsignedInt(bytes[offset + 3]);
            if (length < 0 || offset + 12L + length > bytes.length) {
                throw new HeronBusinessException(400, "media_asset_image_invalid", "PNG 块长度越界或被截断");
            }
            String type = new String(bytes, offset + 4, 4, StandardCharsets.US_ASCII);
            CRC32 crc = new CRC32();
            crc.update(bytes, offset + 4, 4 + length);
            if (Byte.toUnsignedInt(bytes[offset + 8 + length]) != (int) (crc.getValue() >>> 24)
                || Byte.toUnsignedInt(bytes[offset + 9 + length]) != (int) ((crc.getValue() >>> 16) & 0xff)
                || Byte.toUnsignedInt(bytes[offset + 10 + length]) != (int) ((crc.getValue() >>> 8) & 0xff)
                || Byte.toUnsignedInt(bytes[offset + 11 + length]) != (int) (crc.getValue() & 0xff)) {
                throw new HeronBusinessException(400, "media_asset_image_invalid", "PNG 块校验和不匹配");
            }
            if (offset == 8 && !"IHDR".equals(type)) {
                throw new HeronBusinessException(400, "media_asset_image_invalid", "PNG 缺少 IHDR 头");
            }
            sawHeader |= "IHDR".equals(type);
            offset += 12 + length;
            if ("IEND".equals(type)) {
                sawEnd = true;
                break;
            }
        }
        if (!sawHeader || !sawEnd || offset != bytes.length) {
            throw new HeronBusinessException(400, "media_asset_image_invalid", "PNG 文件截断或包含非法尾随数据");
        }
    }

    // shortcut: 原图同构缩放用 dHash 去重；若需检测裁剪或加框版本，再用更强的相似度算法。
    private static long differenceHash(BufferedImage image) {
        long hash = 0;
        for (int y = 0; y < 8; y++) {
            int row = (2 * y + 1) * image.getHeight() / 16;
            int previous = luminance(image.getRGB(image.getWidth() / 18, row));
            for (int x = 1; x <= 8; x++) {
                int current = luminance(image.getRGB((2 * x + 1) * image.getWidth() / 18, row));
                hash = (hash << 1) | (previous > current ? 1 : 0);
                previous = current;
            }
        }
        return hash;
    }

    private static int luminance(int rgb) {
        return 299 * ((rgb >>> 16) & 255) + 587 * ((rgb >>> 8) & 255) + 114 * (rgb & 255);
    }

    /** 已完整解码的图像事实，不信任远端声明的 MIME 或尺寸。 */
    public record ImageInfo(String format, String mediaType, int width, int height, long differenceHash) { }
}
