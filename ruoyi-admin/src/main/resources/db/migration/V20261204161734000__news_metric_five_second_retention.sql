-- 5 秒留存：判断「标题骗进来」还是「内容真留人」的最短信号。
-- 平台侧没有开放接口时先人工回填，字段固定，后续自动回流不再改表。
alter table heron_news_metric
    add column five_second_retention decimal(5, 4) null comment '5 秒留存率，0-1' after completion_rate;
