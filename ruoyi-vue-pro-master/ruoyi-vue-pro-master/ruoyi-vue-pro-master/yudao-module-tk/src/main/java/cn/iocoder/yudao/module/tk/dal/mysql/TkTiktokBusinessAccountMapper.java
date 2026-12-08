package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAccountPageReqVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TkTiktokBusinessAccountMapper extends BaseMapperX<TkTiktokBusinessAccountDO> {

    default PageResult<TkTiktokBusinessAccountDO> selectPage(TkTiktokBusinessAccountPageReqVO reqVO, TkUserScope scope) {
        return selectPage(reqVO, new LambdaQueryWrapperX<TkTiktokBusinessAccountDO>()
                .eqIfPresent(TkTiktokBusinessAccountDO::getTenantId, scope.isGlobalPlatformView() ? null : scope.getTenantId())
                .eqIfPresent(TkTiktokBusinessAccountDO::getCompanyId, scope.isPlatformAdmin() ? reqVO.getCompanyId() : null)
                .eqIfPresent(TkTiktokBusinessAccountDO::getTokenStatus, reqVO.getTokenStatus())
                .eqIfPresent(TkTiktokBusinessAccountDO::getAuthStatus, reqVO.getAuthStatus())
                .and(StrUtil.isNotBlank(reqVO.getKeyword()), wrapper -> wrapper
                        .like(TkTiktokBusinessAccountDO::getDisplayName, reqVO.getKeyword())
                        .or()
                        .like(TkTiktokBusinessAccountDO::getUsername, reqVO.getKeyword())
                        .or()
                        .like(TkTiktokBusinessAccountDO::getOpenId, reqVO.getKeyword()))
                // OpenAPI v2 relay partitions use negative tenant IDs, even in the global view.
                .gt(TkTiktokBusinessAccountDO::getTenantId, 0L)
                .orderByDesc(TkTiktokBusinessAccountDO::getId));
    }

    default TkTiktokBusinessAccountDO selectByTenantIdAndOpenId(Long tenantId, String openId) {
        return selectOne(new LambdaQueryWrapperX<TkTiktokBusinessAccountDO>()
                .eq(TkTiktokBusinessAccountDO::getTenantId, tenantId)
                .eq(TkTiktokBusinessAccountDO::getOpenId, openId));
    }

    default List<TkTiktokBusinessAccountDO> selectExpiringAuthorizedAccounts(LocalDateTime activeAfter,
                                                                             LocalDateTime expireBefore,
                                                                             int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return selectList(new LambdaQueryWrapperX<TkTiktokBusinessAccountDO>()
                .eq(TkTiktokBusinessAccountDO::getStatus, 0)
                .eq(TkTiktokBusinessAccountDO::getAuthStatus, "AUTHORIZED")
                .isNotNull(TkTiktokBusinessAccountDO::getRefreshTokenCipher)
                .gt(TkTiktokBusinessAccountDO::getRefreshTokenExpireTime, LocalDateTime.now())
                .and(wrapper -> wrapper.isNull(TkTiktokBusinessAccountDO::getAccessTokenExpireTime)
                        .or().le(TkTiktokBusinessAccountDO::getAccessTokenExpireTime, expireBefore))
                .and(wrapper -> wrapper.ge(TkTiktokBusinessAccountDO::getLastAuthTime, activeAfter)
                        .or().isNull(TkTiktokBusinessAccountDO::getLastAuthTime))
                .orderByAsc(TkTiktokBusinessAccountDO::getAccessTokenExpireTime)
                .last("LIMIT " + safeLimit));
    }
}
