package cn.iocoder.yudao.module.tk.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.*;

import java.time.LocalDateTime;

@TableName("tk_tiktok_one_attach_publish")
@KeySequence("tk_tiktok_one_attach_publish_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TkTiktokOneAttachPublishDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long companyId;
    private Long onePublishId;
    private Long businessAccountId;
    private String openId;
    private String officialInviteLink;
    private String campaignId;
    private String videoUrl;
    private String caption;
    private String privacyLevel;
    private String shareId;
    private String postIds;
    private String attachStatus;
    private String joinStatus;
    private String publishStatus;
    private String tokenInfoScopes;
    private String failReason;
    private LocalDateTime lastPollTime;
    private LocalDateTime publishedTime;
    private Integer watchNowVerified;
}
