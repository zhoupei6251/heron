package org.dromara.heron.kernel.execution;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.dromara.common.mybatis.core.mapper.LambdaCrudChainWrapper;
import org.dromara.heron.api.IProductionDomain;
import org.dromara.heron.domain.HeronProductionLane;
import org.dromara.heron.domain.HeronProductionTask;
import org.dromara.heron.domain.HeronTaskStep;
import org.dromara.heron.domain.bo.ProductionFailureBo;
import org.dromara.heron.domain.enums.ProductionBizType;
import org.dromara.heron.domain.vo.ProductionResultVo;
import org.dromara.heron.domain.vo.ProductionRunVo;
import org.dromara.heron.kernel.artifact.ProductionArtifactService;
import org.dromara.heron.kernel.support.HeronAccessService;
import org.dromara.heron.persistence.mapper.HeronProductionLaneMapper;
import org.dromara.heron.persistence.mapper.HeronProductionTaskMapper;
import org.dromara.heron.persistence.mapper.HeronTaskStepMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ProductionTerminalStateTest {

    @BeforeAll
    static void initTableInfo() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "production");
        TableInfoHelper.initTableInfo(assistant, HeronProductionTask.class);
        TableInfoHelper.initTableInfo(assistant, HeronTaskStep.class);
    }

    @ParameterizedTest
    @CsvSource({
        "running,fail,failed",
        "running,succeed,succeeded",
        "queued,cancel,cancelled",
        "cancelling,finish,cancelled",
        "cancelling,unknown,failed",
        "cancelling,abandon,failed"
    })
    @SuppressWarnings("unchecked")
    void releaseSeesTerminalStatus(String initial, String action, String expected) {
        var run = new ProductionRunVo(10L, ProductionBizType.article_line, 20L, 10L, 1, "token", "{}", true);
        var task = new HeronProductionTask();
        task.setId(run.taskId());
        task.setBizId(run.bizId());
        task.setActorId(1L);
        task.setOwnerId(1L);
        task.setBizType(run.bizType().name());
        task.setAttemptNo(run.attemptNo());
        task.setRunToken(run.runToken());
        task.setStatus(initial);
        var tasks = mock(HeronProductionTaskMapper.class);
        when(tasks.selectById(10L)).thenReturn(task);
        when(tasks.lockById(10L)).thenReturn(task);
        var update = new LambdaCrudChainWrapper<>(tasks);
        when(tasks.update(any(Wrapper.class))).thenReturn(1);
        when(tasks.lambda()).thenReturn(update);
        var steps = mock(HeronTaskStepMapper.class);
        when(steps.lambda()).thenAnswer(call -> new LambdaCrudChainWrapper<>(steps));
        var lanes = mock(HeronProductionLaneMapper.class);
        when(lanes.lockByType(run.bizType())).thenReturn(new HeronProductionLane());
        var domains = mock(ApplicationContext.class);
        var domain = mock(IProductionDomain.class);
        doAnswer(call -> {
            assertEquals("running", task.getStatus(), "视频完成校验依赖锁定时的 running 状态");
            return null;
        }).when(domain).complete(any(), any());
        when(domains.getBean("articleProductionDomain", IProductionDomain.class)).thenReturn(domain);
        var notifications = mock(ProductionNotificationService.class);
        var execution = new ProductionExecutionServiceImpl(tasks, lanes, steps, null, domains,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            mock(ProductionArtifactService.class), notifications, null);

        switch (action) {
            case "fail" -> assertTrue(execution.fail(run, new ProductionFailureBo("bad", null, null, "失败", false)));
            case "succeed" -> assertTrue(execution.succeed(run, new ProductionResultVo(List.of(), "{}")));
            case "cancel" -> new ProductionServiceImpl(tasks, lanes, steps, null, domains,
                mock(HeronAccessService.class), notifications, null).cancel(10L);
            case "finish" -> assertTrue(execution.finishCancellation(run, true, false));
            case "unknown" -> assertTrue(execution.finishCancellation(run, true, true));
            case "abandon" -> assertTrue(execution.abandonRecovered(run, "expired", "租约过期"));
            default -> throw new IllegalArgumentException(action);
        }

        assertTrue(update.getParamNameValuePairs().containsValue(expected));
        verify(domain).release(argThat(released -> expected.equals(released.getStatus())));
    }
}
