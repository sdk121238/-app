package com.example.vitiligo.data.repository

/** 统一删除用例边界，在线工作区先确认远端删除，再进行已有本地事务和照片清理。 */
fun interface PatientDeletion {
    /** 删除患者及关联内容，返回未能清理的照片数量。 */
    suspend fun delete(patientId: String): Int
}
