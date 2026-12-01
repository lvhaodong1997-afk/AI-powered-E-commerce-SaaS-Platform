-- 商务发布中心：纯 Business Organic 发布记录 + 菜单（可重复执行的增量脚本）
-- 与「视频发布中心」的 Content Posting 发布互不混用。不删除原「发布并挂载」。
-- 使用 GET_LOCK 串行化 MAX(id)+1，避免并发插入撞号；已存在的菜单/授权不会重复写入。不用 LOCK TABLES，以免 INSERT ... SELECT 再读同一张表时报 1100。

CREATE TABLE IF NOT EXISTS `tk_tiktok_business_publish` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '编号',
  `tenant_id` bigint NOT NULL DEFAULT 0 COMMENT '租户编号',
  `company_id` bigint DEFAULT NULL COMMENT '公司编号',
  `business_account_id` bigint NOT NULL COMMENT '商务发布账号编号',
  `open_id` varchar(128) NOT NULL COMMENT 'TikTok open_id / business_id',
  `media_type` varchar(16) NOT NULL COMMENT 'VIDEO / PHOTO',
  `draft_flag` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否发到草稿箱',
  `caption` varchar(4000) DEFAULT NULL COMMENT '文案',
  `media_urls` text DEFAULT NULL COMMENT '已验证媒体 URL，JSON 数组',
  `share_id` varchar(191) DEFAULT NULL COMMENT '官方 share_id / publish_id',
  `official_status` varchar(64) DEFAULT NULL COMMENT '官方发布状态',
  `official_message` varchar(1000) DEFAULT NULL COMMENT '官方返回信息',
  `official_payload` mediumtext DEFAULT NULL COMMENT '官方响应摘要',
  `fail_reason` varchar(1000) DEFAULT NULL COMMENT '失败原因',
  `last_poll_time` datetime DEFAULT NULL COMMENT '最近轮询时间',
  `creator` varchar(64) DEFAULT '' COMMENT '创建者',
  `create_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updater` varchar(64) DEFAULT '' COMMENT '更新者',
  `update_time` datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` bit(1) NOT NULL DEFAULT b'0' COMMENT '是否删除',
  PRIMARY KEY (`id`),
  KEY `idx_tk_biz_publish_tenant_account` (`tenant_id`, `business_account_id`, `id`),
  KEY `idx_tk_biz_publish_share` (`share_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='TikTok 商务 Organic 纯发布记录';

-- 使用会话级 GET_LOCK 串行化 MAX(id)+1，避免并发插入撞号。
SELECT GET_LOCK('tk_business_publish_center_menu', 30) INTO @tk_menu_lock;

SELECT MIN(parent_id) INTO @tk_parent FROM `system_menu`
WHERE permission = 'tk:video-publish-center:query' AND type = 2 AND deleted = b'0';

SELECT COALESCE(MAX(id), 0) + 1 INTO @tk_menu_id FROM `system_menu`;
INSERT INTO `system_menu` (id, name, permission, type, sort, parent_id, path, icon, component, component_name,
                         status, visible, keep_alive, always_show, creator, create_time, updater, update_time, deleted)
SELECT @tk_menu_id, '商务发布中心', 'tk:business-publish-center:query', 2, 5, @tk_parent,
       'business-publish-center', 'ep:briefcase', 'tk/business-publish-center/index', 'TkBusinessPublishCenter',
       0, b'1', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'
WHERE @tk_parent IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM `system_menu` WHERE permission = 'tk:business-publish-center:query' AND deleted = b'0'
);

SELECT MIN(id) INTO @tk_biz_menu FROM `system_menu`
WHERE permission = 'tk:business-publish-center:query' AND deleted = b'0';

SELECT COALESCE(MAX(id), 0) + 1 INTO @tk_menu_id FROM `system_menu`;
INSERT INTO `system_menu` (id, name, permission, type, sort, parent_id, path, icon, component, component_name,
                         status, visible, keep_alive, always_show, creator, create_time, updater, update_time, deleted)
SELECT @tk_menu_id, '商务发布创建', 'tk:business-publish-center:create', 3, 1, @tk_biz_menu,
       '', '', '', NULL, 0, b'0', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'
WHERE @tk_biz_menu IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM `system_menu` WHERE permission = 'tk:business-publish-center:create' AND deleted = b'0'
);

SELECT COALESCE(MAX(id), 0) + 1 INTO @tk_menu_id FROM `system_menu`;
INSERT INTO `system_menu` (id, name, permission, type, sort, parent_id, path, icon, component, component_name,
                         status, visible, keep_alive, always_show, creator, create_time, updater, update_time, deleted)
SELECT @tk_menu_id, '商务发布更新', 'tk:business-publish-center:update', 3, 2, @tk_biz_menu,
       '', '', '', NULL, 0, b'0', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'
WHERE @tk_biz_menu IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM `system_menu` WHERE permission = 'tk:business-publish-center:update' AND deleted = b'0'
);

SELECT COALESCE(MAX(id), 0) + 1 INTO @tk_menu_id FROM `system_menu`;
INSERT INTO `system_menu` (id, name, permission, type, sort, parent_id, path, icon, component, component_name,
                         status, visible, keep_alive, always_show, creator, create_time, updater, update_time, deleted)
SELECT @tk_menu_id, '商务发布删除', 'tk:business-publish-center:delete', 3, 3, @tk_biz_menu,
       '', '', '', NULL, 0, b'0', b'1', b'1', 'admin', NOW(), 'admin', NOW(), b'0'
WHERE @tk_biz_menu IS NOT NULL AND NOT EXISTS (
    SELECT 1 FROM `system_menu` WHERE permission = 'tk:business-publish-center:delete' AND deleted = b'0'
);

-- 将菜单授权给已经拥有「TK素材工厂」父菜单或「视频发布中心」的角色（含各租户）
INSERT INTO `system_role_menu` (`role_id`, `menu_id`, `creator`, `create_time`, `updater`, `update_time`, `deleted`, `tenant_id`)
SELECT rm.role_id, child.id, 'admin', NOW(), 'admin', NOW(), b'0', rm.tenant_id
FROM `system_role_menu` rm
JOIN `system_menu` parent ON parent.id = rm.menu_id AND parent.deleted = b'0'
JOIN `system_menu` child ON child.permission IN (
        'tk:business-publish-center:query',
        'tk:business-publish-center:create',
        'tk:business-publish-center:update',
        'tk:business-publish-center:delete'
    ) AND child.deleted = b'0'
WHERE rm.deleted = b'0'
  AND (parent.id = @tk_parent OR parent.permission = 'tk:video-publish-center:query')
  AND NOT EXISTS (
    SELECT 1 FROM `system_role_menu` existing
    WHERE existing.role_id = rm.role_id
      AND existing.menu_id = child.id
      AND existing.deleted = b'0'
      AND existing.tenant_id = rm.tenant_id
  );

SELECT RELEASE_LOCK('tk_business_publish_center_menu');
