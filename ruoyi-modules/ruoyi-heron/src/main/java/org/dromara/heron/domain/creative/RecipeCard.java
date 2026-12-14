package org.dromara.heron.domain.creative;

/** 弹药库候选：id 用来引用，一句话摘要让导演选得动——只给 id 时模型等于在猜。 */
public record RecipeCard(String id, String summary) { }
