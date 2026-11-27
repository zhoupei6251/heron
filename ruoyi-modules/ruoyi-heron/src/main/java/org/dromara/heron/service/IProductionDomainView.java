package org.dromara.heron.service;

import org.dromara.heron.domain.HeronVideoVersion;
import org.dromara.heron.domain.vo.NewsFileVo;
import org.dromara.heron.domain.vo.ProductionArtifactVo;

/** 质检/修复需要的生产域只读视图；实现方决定线类型与文件打开方式。 */
public interface IProductionDomainView {

    /** 该版本是否属于数据看板线。 */
    boolean dataBoard(HeronVideoVersion version);

    /** 该版本是否属于趋势线。 */
    boolean trend(HeronVideoVersion version);

    /** 该版本是否属于知识解释线。 */
    boolean knowledgeExplainer(HeronVideoVersion version);

    /** 打开该版本的一个产物文件，调用方负责关闭。 */
    NewsFileVo openFile(HeronVideoVersion version, ProductionArtifactVo file);
}
