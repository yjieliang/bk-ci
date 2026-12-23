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

package com.tencent.devops.process.pojo.`var`

import com.tencent.devops.common.pipeline.Model
import com.tencent.devops.common.pipeline.enums.PublicVarGroupReferenceTypeEnum
import io.swagger.v3.oas.annotations.media.Schema

@Schema(title = "变量组模型转换-更换变量组请求")
data class VarGroupModelReplaceReq(
    @get:Schema(title = "当前编辑中的模型（草稿）", required = true)
    val model: Model,
    @get:Schema(title = "待更换的变量组名称", required = true)
    val groupName: String,
    @get:Schema(title = "目标变量组名称", required = true)
    val newGroupName: String,
    @get:Schema(title = "目标变量组版本号（空表示跟随最新）", required = false)
    val newGroupVersion: Int? = null,
    @get:Schema(title = "目标变量组版本名称", required = false)
    val newGroupVersionName: String? = null,
    @get:Schema(title = "资源类型（PIPELINE/TEMPLATE）", required = false)
    val resourceType: PublicVarGroupReferenceTypeEnum = PublicVarGroupReferenceTypeEnum.PIPELINE,
    @get:Schema(title = "资源ID（新建时可为空）", required = false)
    val resourceId: String? = null,
    @get:Schema(title = "仅计算预览，不返回转换后的模型", required = false)
    val preview: Boolean = false
)
