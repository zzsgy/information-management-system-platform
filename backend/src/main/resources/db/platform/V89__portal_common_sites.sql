-- 常用网站与快捷入口独立维护，现有链接保持原分类。
ALTER TABLE portal.site DROP CONSTRAINT site_category_check,
    ADD CONSTRAINT site_category_check CHECK (category IN ('QUICK_LINK', 'COMMON_SITE', 'ONLINE_TOOL', 'SOFTWARE_DOWNLOAD'));
