package org.dromara.heron.config.properties;

import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 视频发布出口配置：抖音/YouTube/沙箱共用，不再混在新闻采集配置里。
 *
 * <p>按出口分：{@code adapter} 决定装配哪个 {@code IPublishAdapter}，
 * 其余字段是该出口的账号、命令、声明、话题与超时。
 */
@Data
@ConfigurationProperties(prefix = "heron.publish")
public class HeronPublishProperties {

    /** 发布出口：sandbox 只跑通链路；douyin-cli 调 social-auto-upload 的 sau；youtube 走 Data API v3。 */
    private String adapter = "sandbox";

    /** sau 可执行文件；用 social-auto-upload 的虚拟环境安装后指向其中的 sau.exe。 */
    private String command = "sau";

    /** sau 登录时用的抖音账号名，一个名字对应一份 cookie。 */
    private String account = "heron";

    /** 抖音自主声明的选项原文（发布页「自主声明」里的文字，如 AI 生成内容相关选项）；留空不声明。 */
    private String declaration = "";

    /** 抖音话题，逗号分隔、不带 #（CLI 会自己加）；留空不贴话题。 */
    private String tags = "";

    /** 浏览器自动化发布耗时几十秒，超时判失败并提示去后台确认。 */
    private int timeoutSeconds = 180;

    /** 发布总编辑的最低自动发布分；低于它宁可空出时段。 */
    private int autoScoreThreshold = 70;

    /** dev/local/test 默认只允许 sandbox；显式打开才允许真实出口。 */
    private boolean allowRealInDev;

    /** YouTube 独立开关；默认关闭，打开仍需补齐 OAuth 凭据。 */
    private boolean youtubeEnabled;

    /** Google OAuth 客户端 ID；由部署环境注入，不写进仓库。 */
    @ToString.Exclude
    private String youtubeClientId;

    /** Google OAuth 客户端密钥；禁止日志输出。 */
    @ToString.Exclude
    private String youtubeClientSecret;

    /** 已取得 offline access 的 OAuth refresh token；禁止日志输出。 */
    @ToString.Exclude
    private String youtubeRefreshToken;

    /** YouTube 新视频可见性；默认 private，显式开启出口也不默认公开。 */
    private String youtubePrivacyStatus = "private";

    /** 冻结在发布尝试里的账号标识；实际目标频道由 OAuth refresh token 授权决定。 */
    private String youtubeAccount = "youtube";
}
