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

import com.tencent.devops.common.pipeline.pojo.BuildFormProperty
import com.tencent.devops.common.pipeline.pojo.`var`.InstanceOriginalRestoreResult

/**
 * 约束实例变量默认值辅助规则（REQ-PL-042 M6）。
 */
object PublicVarInstanceVarUtils {

    /**
     * 模板默认值失效时，实例取消跟随并尝试恢复实例原值：
     * - 原值仍有效 -> 自动恢复原值；
     * - 无有效原值 -> 不擅自填变量组默认值，提示用户重新设置。
     */
    fun resolveTemplateInvalidRestore(
        prop: BuildFormProperty,
        originalInstanceValue: Any?
    ): InstanceOriginalRestoreResult {
        if (originalInstanceValue != null && PublicVarOverrideUtils.isValueValidWithRequired(prop, originalInstanceValue)) {
            return InstanceOriginalRestoreResult(
                restoredValue = PublicVarOverrideUtils.convertValue(prop, originalInstanceValue),
                restored = true,
                needUserReset = false,
                message = "模板默认值已失效，已取消跟随并恢复有效的实例原值"
            )
        }
        return InstanceOriginalRestoreResult(
            restoredValue = null,
            restored = false,
            needUserReset = true,
            message = "模板默认值已失效且实例原值已不适用（或无原值），请重新设置有效默认值或恢复跟随"
        )
    }
}
