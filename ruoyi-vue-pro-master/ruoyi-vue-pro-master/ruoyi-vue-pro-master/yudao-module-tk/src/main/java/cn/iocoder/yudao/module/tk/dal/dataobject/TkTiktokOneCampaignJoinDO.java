package cn.iocoder.yudao.module.tk.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.*;

import java.time.LocalDateTime;

@TableName("tk_tiktok_one_campaign_join")
@KeySequence("tk_tiktok_one_campaign_join_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TkTiktokOneCampaignJoinDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long companyId;
    private Long businessAccountId;
    private String openId;
    private String officialInviteLink;
    private String campaignId;
    private String joinStatus;
    private String tiktokRequestId;
    private String failReason;
    private LocalDateTime joinedTime;
}
