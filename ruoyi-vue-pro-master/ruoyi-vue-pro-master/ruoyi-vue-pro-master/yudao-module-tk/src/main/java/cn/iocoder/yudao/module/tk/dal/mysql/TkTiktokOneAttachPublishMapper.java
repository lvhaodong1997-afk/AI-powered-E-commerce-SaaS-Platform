package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokOneAttachPublishDO;
import org.apache.ibatis.annotations.Mapper;

import java.time.LocalDateTime;

@Mapper
public interface TkTiktokOneAttachPublishMapper extends BaseMapperX<TkTiktokOneAttachPublishDO> {

    default PageResult<TkTiktokOneAttachPublishDO> selectPage(PageParam param, Long companyId, Long onePublishId) {
        return selectPage(param, new LambdaQueryWrapperX<TkTiktokOneAttachPublishDO>()
                .eqIfPresent(TkTiktokOneAttachPublishDO::getCompanyId, companyId)
                .eqIfPresent(TkTiktokOneAttachPublishDO::getOnePublishId, onePublishId)
                .orderByDesc(TkTiktokOneAttachPublishDO::getId));
    }

    default long countAttemptsSince(Long businessAccountId, LocalDateTime since) {
        return selectCount(new LambdaQueryWrapperX<TkTiktokOneAttachPublishDO>()
                .eq(TkTiktokOneAttachPublishDO::getBusinessAccountId, businessAccountId)
                .ge(TkTiktokOneAttachPublishDO::getCreateTime, since)
                .ne(TkTiktokOneAttachPublishDO::getAttachStatus, "RATE_LIMITED"));
    }
}
