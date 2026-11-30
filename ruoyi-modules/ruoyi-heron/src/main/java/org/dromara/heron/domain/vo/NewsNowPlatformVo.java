package org.dromara.heron.domain.vo;

import lombok.Data;

/** NewsNow 平台目录项：地址由部署基址拼出，enabled 表示同平台来源已存在。 */
@Data
public class NewsNowPlatformVo {

    /** NewsNow 平台目录 id。 */
    private String platformId;

    private String name;

    /** 订阅地址，由部署基址与平台 id 拼出。 */
    private String url;

    /** 是否已有同平台来源；只表示已存在，不表示已启用。 */
    private boolean enabled;
}
