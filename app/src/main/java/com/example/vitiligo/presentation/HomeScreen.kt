/** V1 主入口页面：以功能卡片连接患者采集流程、离线队列和标定贴打印说明。 */
package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(onPatients: () -> Unit, onUploadQueue: () -> Unit, onCalibrationTarget: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("白癜风数字化随访", style = MaterialTheme.typography.headlineMedium)
        Text("V1 离线采集", style = MaterialTheme.typography.bodyLarge)
        FeatureCard("患者管理", "创建患者并进入病灶管理", onPatients)
        FeatureCard("采集流程", "选择患者 → 病灶 → CameraX 拍照 → 本地保存", onPatients)
        FeatureCard("待上传队列", "查看本地保存、等待后端同步的采集记录", onUploadQueue)
        FeatureCard("标定贴打印", "生成 V1 ArUco 标定贴 PDF（实际尺寸）", onCalibrationTarget)
        Text("使用说明：先进入患者管理创建患者，再创建病灶并点击“开始采集”。", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun FeatureCard(title: String, description: String, onClick: () -> Unit) {
    // 将首页入口统一为简短说明加按钮，具体跳转由父级传入，卡片本身不持有导航依赖。
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(description)
            Button(onClick = onClick) { Text("进入") }
        }
    }
}
