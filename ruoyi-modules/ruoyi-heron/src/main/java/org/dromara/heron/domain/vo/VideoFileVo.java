package org.dromara.heron.domain.vo;

import java.io.IOException;
import java.io.InputStream;

/**
 * 仅供 controller 消费的已校验打开句柄，不序列化到 JSON。
 *
 * @param fileName  下载文件名
 * @param mediaType 内容类型
 * @param bytes     内容字节数
 * @param sha256    内容指纹
 * @param content   打开的输入流，随记录 close 关闭
 */
public record VideoFileVo(String fileName, String mediaType, long bytes, String sha256,
                         InputStream content) implements AutoCloseable {
    @Override public void close() throws IOException { content.close(); }
}
