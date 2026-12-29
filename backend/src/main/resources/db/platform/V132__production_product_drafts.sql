-- 规格随产品登记，旧产品保留空规格。草稿不创建产品或路线，避免未完成的工艺被建批使用。
ALTER TABLE portal.production_product ADD COLUMN specification text NOT NULL DEFAULT '';
COMMENT ON COLUMN portal.production_product.specification IS '产品规格，含单位的显示文本，可留空';

CREATE TABLE portal.production_product_draft (
    id uuid PRIMARY KEY,
    product_id uuid UNIQUE REFERENCES portal.production_product,
    owner_id uuid NOT NULL REFERENCES iam.user_account,
    body jsonb NOT NULL,
    version integer NOT NULL DEFAULT 1,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
COMMENT ON TABLE portal.production_product_draft IS '产品工艺编辑草稿，启用或放弃后清除';
COMMENT ON COLUMN portal.production_product_draft.id IS '独立草稿标识，不可用作建批产品标识';
COMMENT ON COLUMN portal.production_product_draft.product_id IS '在用产品只保留一份在编工艺，未登记的新产品为空';
COMMENT ON COLUMN portal.production_product_draft.owner_id IS '登记岗指定的产品负责人';
COMMENT ON COLUMN portal.production_product_draft.body IS '待启用的产品字段及工序，允许详细步骤未填完';
COMMENT ON COLUMN portal.production_product_draft.version IS '草稿版本，与已启用的产品版本分开校验';
COMMENT ON COLUMN portal.production_product_draft.updated_at IS '最近一次保存时间，列表按此倒序';
