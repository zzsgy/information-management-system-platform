-- 同事圈由九个频道归并为六类；迁移保留所有主帖、评论、审核状态及既有马甲。
CREATE TABLE portal.community_tag (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    channel text NOT NULL CHECK (channel IN ('TEA','TECH','CAMPUS','HOBBY','MARKET','IDEAS')),
    name varchar(24) NOT NULL CHECK (length(btrim(name)) > 0),
    normalized_name text NOT NULL CHECK (normalized_name <> ''),
    merged_into uuid,
    row_version integer NOT NULL DEFAULT 1,
    UNIQUE (channel, normalized_name),
    UNIQUE (channel, id),
    FOREIGN KEY (channel, merged_into) REFERENCES portal.community_tag(channel, id),
    CHECK (id <> merged_into)
);
CREATE INDEX community_tag_aliases ON portal.community_tag(merged_into) WHERE merged_into IS NOT NULL;

CREATE TABLE portal.community_post_tag (
    post_id uuid NOT NULL REFERENCES portal.community_content(id) ON DELETE CASCADE,
    tag_id uuid NOT NULL REFERENCES portal.community_tag(id),
    position smallint NOT NULL CHECK (position BETWEEN 1 AND 3),
    PRIMARY KEY (post_id, tag_id),
    UNIQUE (post_id, position)
);
CREATE INDEX community_posts_by_tag ON portal.community_post_tag(tag_id, post_id);

-- 用原频道可确定的分类和主题回填，避免根据帖子文字猜测具体兴趣或改动正文。
CREATE TEMPORARY TABLE community_category_map(old_channel text PRIMARY KEY, channel text, tag text) ON COMMIT DROP;
INSERT INTO community_category_map VALUES
    ('TEA','TEA','茶水间八卦'), ('DAILY','TEA','工作日常'),
    ('TECH','TECH','技术与工艺互助'), ('TIPS','TECH','经验分享'),
    ('CAMPUS','CAMPUS','食堂与园区生活'),
    ('HOBBY','HOBBY','兴趣交流'), ('EVENT','HOBBY','活动约伴'),
    ('MARKET','MARKET','闲置转让与拼单'), ('IDEAS','IDEAS','吐槽与建议');
INSERT INTO portal.community_tag(channel, name, normalized_name)
SELECT m.channel, m.tag, m.tag FROM community_category_map m
 WHERE EXISTS (SELECT 1 FROM portal.community_content p WHERE p.parent_id IS NULL AND p.channel=m.old_channel);
INSERT INTO portal.community_post_tag(post_id,tag_id,position)
SELECT p.id,t.id,1 FROM portal.community_content p
 JOIN community_category_map m ON m.old_channel=p.channel
 JOIN portal.community_tag t ON t.channel=m.channel AND t.normalized_name=m.tag
 WHERE p.parent_id IS NULL;
UPDATE portal.community_content c SET channel=m.channel FROM community_category_map m
 WHERE c.channel=m.old_channel AND c.channel<>m.channel;
ALTER TABLE portal.community_content DROP CONSTRAINT community_content_channel_check,
    ADD CONSTRAINT community_content_channel_check CHECK (channel IN ('TEA','TECH','CAMPUS','HOBBY','MARKET','IDEAS'));

COMMENT ON TABLE portal.community_tag IS '社区分类内共享的标签；合并后的名称永久指向本分类保留的标签';
COMMENT ON COLUMN portal.community_tag.id IS '标签稳定标识';
COMMENT ON COLUMN portal.community_tag.channel IS '所属六大话题分类之一';
COMMENT ON COLUMN portal.community_tag.name IS '员工发布时保存的展示名称';
COMMENT ON COLUMN portal.community_tag.normalized_name IS '分类内去重的规范化名称';
COMMENT ON COLUMN portal.community_tag.merged_into IS '合并后保留的正式标签标识，正式标签自身为空';
COMMENT ON COLUMN portal.community_tag.row_version IS '管理员合并时的乐观锁版本';
COMMENT ON TABLE portal.community_post_tag IS '社区主帖的有序标签；公开数量由主帖当前审核状态实时决定';
COMMENT ON COLUMN portal.community_post_tag.post_id IS '标签所属的主帖';
COMMENT ON COLUMN portal.community_post_tag.tag_id IS '当前有效的正式标签';
COMMENT ON COLUMN portal.community_post_tag.position IS '主帖发布时的标签顺序，从一至三';
