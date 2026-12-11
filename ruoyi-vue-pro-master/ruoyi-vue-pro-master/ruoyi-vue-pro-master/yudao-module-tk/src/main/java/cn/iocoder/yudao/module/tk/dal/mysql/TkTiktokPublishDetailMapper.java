package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokPublishDetailPageReqVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokPublishDetailDO;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

@Mapper
public interface TkTiktokPublishDetailMapper extends BaseMapperX<TkTiktokPublishDetailDO> {

    default PageResult<TkTiktokPublishDetailDO> selectPage(TkTiktokPublishDetailPageReqVO reqVO, TkUserScope scope) {
        return selectPage(reqVO, new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .eqIfPresent(TkTiktokPublishDetailDO::getTenantId, scope.isGlobalPlatformView() ? null : scope.getTenantId())
                .eqIfPresent(TkTiktokPublishDetailDO::getCompanyId, scope.isPlatformAdmin() ? reqVO.getCompanyId() : null)
                .eqIfPresent(TkTiktokPublishDetailDO::getCreator, scope.canReadAllTenantRecords() ? null : scope.getUserIdString())
                .eqIfPresent(TkTiktokPublishDetailDO::getPublishTaskId, reqVO.getPublishTaskId())
                .eqIfPresent(TkTiktokPublishDetailDO::getAccountId, reqVO.getAccountId())
                .eqIfPresent(TkTiktokPublishDetailDO::getBusinessTraceId, reqVO.getBusinessTraceId())
                .eqIfPresent(TkTiktokPublishDetailDO::getStatus, reqVO.getStatus())
                .eqIfPresent(TkTiktokPublishDetailDO::getTiktokStatus, reqVO.getTiktokStatus())
                .and(StrUtil.isNotBlank(reqVO.getKeyword()), wrapper -> wrapper
                        .like(TkTiktokPublishDetailDO::getAccountDisplayName, reqVO.getKeyword())
                        .or()
                        .like(TkTiktokPublishDetailDO::getPublishId, reqVO.getKeyword()))
                .orderByDesc(TkTiktokPublishDetailDO::getId));
    }

    default List<TkTiktokPublishDetailDO> selectListByTaskId(Long taskId) {
        return selectList(TkTiktokPublishDetailDO::getPublishTaskId, taskId);
    }

    default TkTiktokPublishDetailDO selectByPublishId(String publishId) {
        return selectByChannelAndPublishId("A", publishId);
    }

    default TkTiktokPublishDetailDO selectByChannelAndPublishId(String channel, String publishId) {
        return selectOne(new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .eq(TkTiktokPublishDetailDO::getChannelId, channel)
                .eq(TkTiktokPublishDetailDO::getPublishId, publishId)
                .apply("BINARY publish_id = {0}", publishId)
                .last("LIMIT 2"));
    }

    default TkTiktokPublishDetailDO selectLatestRegisteredTargetByGenerationTaskId(Long generationTaskId) {
        return selectOne(new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .eq(TkTiktokPublishDetailDO::getGenerationTaskId, generationTaskId)
                .orderByDesc(TkTiktokPublishDetailDO::getId)
                .last("LIMIT 1"));
    }

    default TkTiktokPublishDetailDO selectLatestRegisteredByGenerationTaskId(Long generationTaskId) {
        return selectOne(new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .eq(TkTiktokPublishDetailDO::getGenerationTaskId, generationTaskId)
                .isNotNull(TkTiktokPublishDetailDO::getPublishUrl)
                .ne(TkTiktokPublishDetailDO::getPublishUrl, "")
                .orderByDesc(TkTiktokPublishDetailDO::getPublishUrlRegisteredTime)
                .orderByDesc(TkTiktokPublishDetailDO::getId)
                .last("LIMIT 1"));
    }

    default List<TkTiktokPublishDetailDO> selectRegisteredByGenerationTaskIds(Collection<Long> generationTaskIds) {
        if (generationTaskIds == null || generationTaskIds.isEmpty()) {
            return Collections.emptyList();
        }
        return selectList(new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .in(TkTiktokPublishDetailDO::getGenerationTaskId, generationTaskIds)
                .isNotNull(TkTiktokPublishDetailDO::getPublishUrl)
                .ne(TkTiktokPublishDetailDO::getPublishUrl, "")
                .orderByDesc(TkTiktokPublishDetailDO::getPublishUrlRegisteredTime)
                .orderByDesc(TkTiktokPublishDetailDO::getId));
    }

    default List<TkTiktokPublishDetailDO> selectStaleProcessingList(LocalDateTime deadline, int limit) {
        return selectList(new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .eq(TkTiktokPublishDetailDO::getStatus, "PROCESSING")
                .isNotNull(TkTiktokPublishDetailDO::getPublishId)
                .and(wrapper -> wrapper
                        .isNull(TkTiktokPublishDetailDO::getLastSyncTime)
                        .or()
                        .le(TkTiktokPublishDetailDO::getLastSyncTime, deadline))
                .and(wrapper -> wrapper
                        .isNull(TkTiktokPublishDetailDO::getLinkNextRetryTime)
                        .or()
                        .le(TkTiktokPublishDetailDO::getLinkNextRetryTime, deadline))
                .orderByAsc(TkTiktokPublishDetailDO::getLastSyncTime)
                .last("LIMIT " + Math.max(1, limit)));
    }

    default List<TkTiktokPublishDetailDO> selectStalePendingList(LocalDateTime deadline, int limit) {
        return selectList(new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .eq(TkTiktokPublishDetailDO::getStatus, "PENDING")
                .le(TkTiktokPublishDetailDO::getUpdateTime, deadline)
                .orderByAsc(TkTiktokPublishDetailDO::getUpdateTime)
                .last("LIMIT " + Math.max(1, limit)));
    }

    @Update("UPDATE tk_tiktok_publish_detail SET status = 'PENDING', tiktok_status = 'LOCAL_PENDING', "
            + "fail_reason = NULL, updater = 'tk-scheduler', update_time = NOW() "
            + "WHERE publish_task_id = #{taskId} AND deleted = b'0' AND status = 'SCHEDULED'")
    int activateScheduled(@Param("taskId") Long taskId);

    @Update("UPDATE tk_tiktok_publish_detail SET status = 'CANCELLED', tiktok_status = 'CANCELLED', "
            + "fail_reason = NULL, last_sync_time = #{now}, updater = 'tk-scheduler', update_time = NOW() "
            + "WHERE publish_task_id = #{taskId} AND deleted = b'0' AND status = 'SCHEDULED'")
    int cancelScheduled(@Param("taskId") Long taskId, @Param("now") LocalDateTime now);


    default List<TkTiktokPublishDetailDO> selectDueProcessingList(LocalDateTime now, int limit) {
        return selectList(new LambdaQueryWrapperX<TkTiktokPublishDetailDO>()
                .eq(TkTiktokPublishDetailDO::getStatus, "PROCESSING")
                .isNotNull(TkTiktokPublishDetailDO::getPublishId)
                .ne(TkTiktokPublishDetailDO::getPublishId, "")
                .and(w -> w.isNull(TkTiktokPublishDetailDO::getNextPollTime)
                        .or().le(TkTiktokPublishDetailDO::getNextPollTime, now))
                .and(w -> w.isNull(TkTiktokPublishDetailDO::getLinkNextRetryTime)
                        .or().le(TkTiktokPublishDetailDO::getLinkNextRetryTime, now))
                .orderByAsc(TkTiktokPublishDetailDO::getNextPollTime)
                .orderByAsc(TkTiktokPublishDetailDO::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }

    @Update("UPDATE tk_tiktok_publish_detail SET status = 'PROCESSING', init_phase = 'RECOVERY_REQUIRED', "
            + "tiktok_status = 'RECOVERY_REQUIRED', fail_reason = 'TikTok 初始化结果待核查，禁止重复提交', "
            + "update_time = NOW() WHERE deleted = 0 AND status IN ('PENDING', 'PROCESSING') "
            + "AND init_phase = 'INIT_IN_FLIGHT' AND (publish_id IS NULL OR publish_id = '') "
            + "AND init_started_at <= #{deadline} ORDER BY id LIMIT #{limit}")
    int classifyStaleUnknownInit(@Param("deadline") LocalDateTime deadline, @Param("limit") int limit);

    @Update("UPDATE tk_tiktok_publish_detail SET next_poll_time = #{nextPollTime} "
            + "WHERE id = #{detailId} AND deleted = 0 AND status = 'PROCESSING' "
            + "AND publish_id IS NOT NULL AND publish_id <> '' "
            + "AND (next_poll_time IS NULL OR next_poll_time <= #{now})")
    int reserveStatusPoll(@Param("detailId") Long detailId, @Param("now") LocalDateTime now,
                          @Param("nextPollTime") LocalDateTime nextPollTime);
}

