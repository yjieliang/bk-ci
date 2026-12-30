/*
 * Tencent is pleased to support the open source community by making BK-CI 蓝鲸持续集成平台 available.
 *
 * Copyright (C) 2019 Tencent.  All rights reserved.
 *
 * BK-CI 蓝鲸持续集成平台 is licensed under the MIT license.
 *
 * A copy of the MIT License is included in this file.
 *
 *
 * Terms of the MIT License:
 * ---------------------------------------------------
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 * documentation files (the "Software"), to deal in the Software without restriction, including without limitation the
 * rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to
 * permit persons to whom the Software is furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of
 * the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT
 * LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN
 * NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
 * SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */

package com.tencent.devops.common.pipeline.utils

import com.tencent.devops.common.pipeline.pojo.`var`.NotifyTriggerTypeEnum
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupNotifyMessage
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupNotifyRecipient
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupNotifyResourceRef
import com.tencent.devops.common.pipeline.pojo.`var`.VarGroupNotifyVarItem

/**
 * 变量组发布通知内容构建（REQ-PL-042 M10 纯规则）：
 * - 同一发布按收件人合并，每个变量变更只说明一次，其下分别列出本人拥有且受影响的流水线/模板版本与访问链接；
 * - 有组查看权限展示允许展示的前后值（敏感双侧脱敏），无权限仅说明变更类型；
 * - 企微超长发送摘要引导查看完整邮件，邮件始终带完整影响范围；
 * - 触发过滤（仅两类触发场景、正常跟随/持续失效/恢复可用/无法确认不通知）由上层依据发布影响项 notifyRequired 组装输入。
 */
object PublicVarGroupNotifyUtils {

    private const val DEFAULT_WEB_BASE_URL = "https://devops.woa.com"

    fun defaultAccessUrl(projectId: String, ref: VarGroupNotifyResourceRef, baseUrl: String = DEFAULT_WEB_BASE_URL): String {
        if (ref.accessUrl.isNotBlank()) return ref.accessUrl
        val cleanBase = baseUrl.trimEnd('/')
        return when (ref.resourceType) {
            "TEMPLATE" -> "$cleanBase/console/template/$projectId/${ref.resourceId}?version=${ref.versionLabel}"
            "INSTANCE" -> "$cleanBase/console/pipeline/$projectId/${ref.resourceId}/detail?instanceType=CONSTRAINT"
            else -> "$cleanBase/console/pipeline/$projectId/${ref.resourceId}/detail"
        }
    }

    fun buildMergedNotifications(
        projectId: String,
        groupName: String,
        releaseVersion: String,
        publisher: String,
        releaseTime: String,
        items: List<VarGroupNotifyVarItem>,
        recipients: List<VarGroupNotifyRecipient>,
        wecomMaxLength: Int = 4500,
        webBaseUrl: String = DEFAULT_WEB_BASE_URL
    ): List<VarGroupNotifyMessage> {
        val result = mutableListOf<VarGroupNotifyMessage>()
        val headerBase = "项目：$projectId\n变量组：$groupName\n发布版本：$releaseVersion\n发布人：$publisher\n发布时间：$releaseTime"
        val advice = "处理建议：默认值失效的变量请前往对应流水线/模板重新设置有效默认值或恢复跟随变量组；转为非入参的变量将使用变量组定义的值。通过链接访问资源时将按您的资源权限进行校验。"

        recipients.distinctBy { it.username }.forEach { recipient ->
            // 过滤出该收件人名下确实有受影响资源的变量；同一变量只保留一项（变更说明一次）
            val recipientVars = items.groupBy { it.varName }.mapNotNull { (_, groupItems) ->
                val item = groupItems.first()
                val myResources = groupItems.flatMap { it.affectedResources }
                    .filter { it.owner == recipient.username }
                    .distinctBy { "${it.resourceId}:${it.versionLabel}" }
                if (myResources.isEmpty()) null else item to myResources
            }
            if (recipientVars.isEmpty()) return@forEach

            val blocks = recipientVars.map { (item, resources) ->
                buildString {
                    val typeLabel = when (item.triggerType) {
                        NotifyTriggerTypeEnum.OVERRIDE_INVALIDATED -> "单独默认值失效"
                        NotifyTriggerTypeEnum.NON_INPUT_DISABLED -> "转为非入参不再生效"
                    }
                    append("【$typeLabel】${item.changeDescWithoutValue}")
                    if (recipient.canViewGroup) {
                        val (oldMasked, newMasked) = PublicVarOverrideUtils.pairMaskedValues(
                            item.sensitive, item.oldValue, item.sensitive, item.newValue
                        )
                        val oldText = if (oldMasked == null) "无" else oldMasked.toString()
                        val newText = if (newMasked == null) "无" else newMasked.toString()
                        append("（原单独设置值：$oldText；变更后变量组定义值：$newText）")
                    } else {
                        append("（仅说明变更类型；如需查看组内属性明细请先获取变量组查看权限）")
                    }
                    append("\n")
                    resources.forEach { r ->
                        val kindLabel = if (r.resourceType == "TEMPLATE") "模板版本" else if (r.resourceType == "INSTANCE") "约束实例" else "流水线版本"
                        val url = defaultAccessUrl(projectId, r, webBaseUrl)
                        append("  - ${r.resourceName}（$kindLabel ${r.versionLabel}）：$url\n")
                    }
                }.trimEnd()
            }

            val fullWecom = buildString {
                append("【蓝盾CI】公共变量组变更影响通知\n").append(headerBase).append("\n")
                append("以下变更影响您拥有且引用该变量组的资源：\n\n")
                append(blocks.joinToString("\n\n"))
                append("\n\n").append(advice)
            }

            var wecomText = fullWecom
            var truncated = false
            if (fullWecom.length > wecomMaxLength) {
                truncated = true
                val varSummary = recipientVars.map { it.first.varName }.take(12).joinToString("、") +
                    if (recipientVars.size > 12) " 等" else ""
                val resourceCount = recipientVars.flatMap { it.second }.map { it.resourceId }.distinct().size
                val summaryText = buildString {
                    append("【蓝盾CI】公共变量组变更摘要\n").append(headerBase).append("\n")
                    append("本次发布共有 ${recipientVars.size} 个变量的重要变更影响您名下约 $resourceCount 个流水线/模板，涉及变量：$varSummary。\n")
                    append("企业微信消息长度超限，此处仅发送摘要；完整影响范围（各变量前后值明细、受影响流水线与模板版本清单、直接访问入口及处理建议）请查看同封邮件通知。")
                }
                wecomText = if (summaryText.length <= wecomMaxLength) {
                    summaryText
                } else {
                    summaryText.take((wecomMaxLength - 3).coerceAtLeast(1)) + "..."
                }
            }

            val emailBody = buildString {
                append("尊敬的 ${recipient.username}：\n\n")
                append("公共变量组「$groupName」已发布新版本，以下变更影响您拥有且受影响的流水线/模板：\n\n")
                append(headerBase).append("\n\n")
                append(blocks.joinToString("\n\n"))
                append("\n\n").append(advice).append("\n")
            }

            result.add(
                VarGroupNotifyMessage(
                    recipient = recipient.username,
                    wecomMessage = wecomText,
                    emailSubject = "【蓝盾CI】变量组 $groupName $releaseVersion 发布影响通知（请及时处理）",
                    emailMessage = emailBody,
                    wecomTruncated = truncated
                )
            )
        }
        return result
    }
}
