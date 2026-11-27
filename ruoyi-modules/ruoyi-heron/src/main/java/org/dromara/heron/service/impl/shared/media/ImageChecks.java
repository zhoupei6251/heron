package org.dromara.heron.service.impl.shared.media;

import org.dromara.heron.domain.HeronBusinessException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** 画面空白检测：联络表与封面共用，避免生产流水线成为媒体能力的依赖方。 */
public final class ImageChecks {

    private ImageChecks() {
    }

    /** 联络表按 3x2 分格逐格取样；整格只剩一两种颜色即判为空白帧。 */
    public static int blankCells(Path sheet) {
        try {
            return blankCells(ImageIO.read(sheet.toFile()), 3, 2);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * 统计画面网格中的空白格数：每格采样不足 3 种颜色即判空白。
     *
     * @return 空白格数，0 表示整幅都有内容；图像不可读抛 409
     */
    public static int blankCells(BufferedImage image, int columns, int rows) {
        if (image == null) {
            throw new HeronBusinessException(409, "news_contact_sheet_unreadable", "画面帧不可读");
        }
        int cellWidth = image.getWidth() / columns;
        int cellHeight = image.getHeight() / rows;
        int blank = 0;
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                Set<Integer> colors = new HashSet<>();
                for (int y = row * cellHeight + 4; y < (row + 1) * cellHeight - 4 && colors.size() < 3; y += 17) {
                    for (int x = column * cellWidth + 4; x < (column + 1) * cellWidth - 4 && colors.size() < 3; x += 17) {
                        colors.add(image.getRGB(x, y) & 0xFFFFFF);
                    }
                }
                if (colors.size() < 3) {
                    blank++;
                }
            }
        }
        return blank;
    }
}
