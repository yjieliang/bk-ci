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

package com.tencent.devops.common.pipeline.pojo.`var`

data class VarGroupPublishVarChange(
    val varName: String,
    val changeTypes: List<String>,
    val oldDefaultValue: Any? = null,
    val newDefaultValue: Any? = null,
    val oldType: String? = null,
    val newType: String? = null,
    val oldOptions: List<String>? = null,
    val newOptions: List<String>? = null,
    val oldRequired: Boolean? = null,
    val newRequired: Boolean? = null,
    val sensitiveMaskedBoth: Boolean = false
) {
    companion object {
        const val TYPE_ADDED = "ADDED"
        const val TYPE_REMOVED = "REMOVED"
        const val TYPE_DEFAULT = "DEFAULT_VALUE"
        const val TYPE_PROPERTY = "VALUE_CONSTRAINT"
        const val TYPE_SENSITIVE = "SENSITIVE"
    }
}
