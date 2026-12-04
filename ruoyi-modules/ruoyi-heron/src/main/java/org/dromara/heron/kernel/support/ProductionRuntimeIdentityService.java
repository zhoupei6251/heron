package org.dromara.heron.kernel.support;

import org.dromara.heron.domain.HeronTaskStep;
import lombok.extern.slf4j.Slf4j;
import org.dromara.heron.domain.enums.ProductionStatus;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.persistence.mapper.HeronTaskStepMapper;
import org.springframework.stereotype.Service;

/**
 * 把监护脚本写出的启动身份落到步骤，恢复时只按该身份核验，不按旧PID猜测。
 */
@Slf4j
@Service
public class ProductionRuntimeIdentityService {

    private static final int MAX_IDENTITY_LENGTH = 4096;

    private final HeronTaskStepMapper stepMapper;

    public ProductionRuntimeIdentityService(HeronTaskStepMapper stepMapper) {
        this.stepMapper = stepMapper;
    }

    /**
     * 把监护脚本写出的启动身份落到当前 running 步骤，并校验任务令牌与尝试号仍匹配。
     *
     * @param identityJson 监护脚本写出的启动身份 JSON
     * @return true 表示身份已持久化到仍有效的 running 尝试；false 表示身份缺失/超长，或任务已不在 running
     */
    public boolean record(ProductionRunVo run, String identityJson) {
        if (identityJson == null || identityJson.isBlank() || identityJson.length() > MAX_IDENTITY_LENGTH) {
            log.warn("执行身份缺失或超长，拒绝登记 taskId={} attempt={} length={}", run.taskId(), run.attemptNo(),
                identityJson == null ? 0 : identityJson.length());
            return false;
        }
        boolean recorded = stepMapper.lambda()
            .set(HeronTaskStep::getRuntimeIdentity, identityJson)
            .eq(HeronTaskStep::getTaskId, run.taskId())
            .eq(HeronTaskStep::getAttemptNo, run.attemptNo())
            .eq(HeronTaskStep::getStatus, ProductionStatus.running.name())
            .exists("SELECT 1 FROM heron_production_task WHERE id = {0} AND run_token = {1} "
                + "AND attempt_no = {2} AND status = 'running'",
                run.taskId(), run.runToken(), run.attemptNo())
            .updateCount() > 0;
        if (!recorded) {
            log.warn("执行身份未能落到 running 步骤 taskId={} attempt={}", run.taskId(), run.attemptNo());
        }
        return recorded;
    }

    /** 读取某次尝试最近登记的身份 JSON；没有则返回 null。 */
    public String latest(long taskId, int attemptNo) {
        HeronTaskStep step = stepMapper.selectLatestIdentity(taskId, attemptNo);
        return step == null ? null : step.getRuntimeIdentity();
    }
}
