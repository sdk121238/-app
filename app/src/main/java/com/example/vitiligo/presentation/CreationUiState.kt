/**
 * 创建患者/病灶的操作状态，由 ViewModel 持有，Activity 旋转不会重置正在进行的写入。
 * completedId 用于通知弹窗关闭；消费完成通知后清空，避免重新进入页面重复显示成功提示。
 */
package com.example.vitiligo.presentation

data class CreationUiState(val saving: Boolean = false, val error: String? = null, val completedId: String? = null)
