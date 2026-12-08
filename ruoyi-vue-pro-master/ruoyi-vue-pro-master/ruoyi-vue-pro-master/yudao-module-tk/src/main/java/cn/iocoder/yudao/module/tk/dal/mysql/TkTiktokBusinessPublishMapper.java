package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessPublishDO;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TkTiktokBusinessPublishMapper extends BaseMapperX<TkTiktokBusinessPublishDO> {

    default PageResult<TkTiktokBusinessPublishDO> selectPage(PageParam pageParam, Long businessAccountId, TkUserScope scope) {
        return selectPage(pageParam, new LambdaQueryWrapperX<TkTiktokBusinessPublishDO>()
                .eqIfPresent(TkTiktokBusinessPublishDO::getTenantId, scope.isGlobalPlatformView() ? null : scope.getTenantId())
                .eqIfPresent(TkTiktokBusinessPublishDO::getBusinessAccountId, businessAccountId)
                .gt(TkTiktokBusinessPublishDO::getTenantId, 0L)
                .orderByDesc(TkTiktokBusinessPublishDO::getId));
    }
}
