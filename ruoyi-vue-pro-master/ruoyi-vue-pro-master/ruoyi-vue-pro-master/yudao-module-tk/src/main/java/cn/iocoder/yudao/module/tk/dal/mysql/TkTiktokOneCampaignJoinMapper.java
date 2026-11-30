package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokOneCampaignJoinDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TkTiktokOneCampaignJoinMapper extends BaseMapperX<TkTiktokOneCampaignJoinDO> {

    default TkTiktokOneCampaignJoinDO selectLatestJoined(Long businessAccountId, String officialInviteLink) {
        return selectOne(new LambdaQueryWrapperX<TkTiktokOneCampaignJoinDO>()
                .eq(TkTiktokOneCampaignJoinDO::getBusinessAccountId, businessAccountId)
                .eq(TkTiktokOneCampaignJoinDO::getOfficialInviteLink, officialInviteLink)
                .eq(TkTiktokOneCampaignJoinDO::getJoinStatus, "JOINED")
                .orderByDesc(TkTiktokOneCampaignJoinDO::getId)
                .last("LIMIT 1"));
    }
}
