package org.dromara.heron.domain;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.dromara.common.mybatis.core.domain.BaseEntity;

/**
 * 子任务 DAG 的有向依赖边；写入后冻结，不在运行中修改。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("heron_task_dependency")
public class HeronTaskDependency extends BaseEntity {

    @TableId private Long id;

    private Long runId;

    private Long taskId;

    private Long dependsOnTaskId;

    /** success：上游成功才解锁；complete：上游终结即解锁。 */
    private String dependencyType;
}
