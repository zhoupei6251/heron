package org.dromara.heron.article.publish.account;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.mybatis.core.query.QueryBuilder;
import org.dromara.heron.config.properties.ArticlePublishProperties;
import org.dromara.heron.domain.HeronBusinessException;
import org.dromara.heron.domain.HeronPublishApproval;
import org.dromara.heron.persistence.mapper.HeronPublishApprovalMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 发布授权闸：PUBLISH 和 TAKEDOWN 两个 scope 都必须在有效期内。
 *
 * <p>审批只由人写入；发布服务只能读，不能把 approved 布尔值写回账号文件。
 * 审批过期/撤销必须在启动浏览器之前拒绝，不能等 worker 打开页面才发现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublishApprovalService {

    private final HeronPublishApprovalMapper approvals;
    private final PublishAccountService accounts;
    private final ArticlePublishProperties policy;

    public void requirePublishApproved(String publishAccountId) {
        if (!policy.isAccountRegistryEnabled() || !policy.isRequireApproval()) return;
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (String scope : List.of("PUBLISH", "TAKEDOWN")) {
            Long count = approvals.selectCount(QueryBuilder.lambda(HeronPublishApproval.class)
                .eq(HeronPublishApproval::getPublishAccountId, publishAccountId)
                .eq(HeronPublishApproval::getScope, scope)
                .isNull(HeronPublishApproval::getRevokedAt)
                .le(HeronPublishApproval::getApprovedAt, now)
                .gt(HeronPublishApproval::getExpiresAt, now).build());
            if (count == null || count == 0) {
                throw new HeronBusinessException(403, "publish_approval_missing",
                    "平台发布账号缺少有效的 " + scope + " 授权");
            }
        }
    }

    public HeronPublishApproval approve(String publishAccountId, String scope, LocalDateTime expiresAt,
                                        Long evidenceArtifactId, String note, long actor) {
        if (!List.of("PUBLISH", "TAKEDOWN").contains(scope)) {
            throw new HeronBusinessException(400, "publish_approval_scope", "审批 scope 只能是 PUBLISH/TAKEDOWN");
        }
        if (expiresAt == null || !expiresAt.isAfter(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new HeronBusinessException(400, "publish_approval_expiry", "审批必须有未来的到期时间");
        }
        accounts.require(publishAccountId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var approval = new HeronPublishApproval();
        approval.setId(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId());
        approval.setPublishAccountId(publishAccountId);
        approval.setScope(scope);
        approval.setEvidenceArtifactId(evidenceArtifactId);
        approval.setApprovedBy(actor);
        approval.setApprovedAt(now);
        approval.setExpiresAt(expiresAt);
        approval.setNote(note);
        approval.setCreateBy(actor);
        approval.setUpdateBy(actor);
        approval.setCreateTime(now);
        approval.setUpdateTime(now);
        approvals.insert(approval);
        log.info("平台发布账号审批已写入 account={} scope={} expiresAt={} actor={}",
            publishAccountId, scope, expiresAt, actor);
        return approval;
    }

    public void revoke(long approvalId, long actor) {
        var approval = approvals.selectById(approvalId);
        if (approval == null) throw new HeronBusinessException(404, "publish_approval_not_found", "审批记录不存在");
        var patch = new HeronPublishApproval();
        patch.setId(approvalId);
        patch.setRevokedAt(LocalDateTime.now(ZoneOffset.UTC));
        patch.setUpdateBy(actor);
        patch.setUpdateTime(patch.getRevokedAt());
        approvals.updateById(patch);
    }

    public List<HeronPublishApproval> list(String publishAccountId) {
        return approvals.selectList(QueryBuilder.lambda(HeronPublishApproval.class)
            .eq(HeronPublishApproval::getPublishAccountId, publishAccountId)
            .orderByDesc(HeronPublishApproval::getApprovedAt).build());
    }
}
