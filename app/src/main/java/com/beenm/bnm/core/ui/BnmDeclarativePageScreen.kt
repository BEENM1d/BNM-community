package com.beenm.bnm.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.beenm.bnm.core.BnmAction
import com.beenm.bnm.core.BnmActionEnvironment
import com.beenm.bnm.core.BnmActionEnvironmentFactory
import com.beenm.bnm.core.BnmActionRunner
import com.beenm.bnm.core.BnmAppShell
import com.beenm.bnm.core.BnmDeclarativePage
import com.beenm.bnm.core.BnmHost
import com.beenm.bnm.core.BnmPrefs
import com.beenm.bnm.core.BnmUiBlock
import com.beenm.bnm.ui.components.BnmBannerType
import com.beenm.bnm.ui.components.BnmChoiceChipRow
import com.beenm.bnm.ui.components.BnmInfoBanner
import com.beenm.bnm.ui.components.BnmListGroup
import com.beenm.bnm.ui.components.BnmNavigationRow
import com.beenm.bnm.ui.components.BnmPageIntro
import com.beenm.bnm.ui.components.BnmPanelCard
import com.beenm.bnm.ui.components.BnmSectionTitle
import com.beenm.bnm.ui.components.BnmSettingRow
import com.beenm.bnm.ui.components.BnmStatusBadge

/**
 * 声明式页面渲染器：把插件 plugin.json 里写的【页面】渲染成真实界面。
 *
 * 插件不用写任何代码，就能：
 *  - 摆标题/说明/按钮/开关/输入/单选/跳转/静态列表/动态文字；
 *  - 点按钮执行动作链（提示、跳转、写设置、复制、开链接、执行命令、执行 BCT、发按键、调用插件动作、条件分支）。
 */
@Composable
fun BnmDeclarativePageScreen(
    page: BnmDeclarativePage,
    pluginId: String,
    shell: BnmAppShell,
    modifier: Modifier = Modifier
) {
    val factory = BnmHost.instanceOrNull()
        ?.services
        ?.get(BnmActionEnvironmentFactory::class)
    val namespace = BnmPrefs.pluginNamespace(pluginId)
    val env: BnmActionEnvironment = remember(factory, namespace, shell) {
        factory?.forNamespace(namespace) ?: MissingEnvironment
    }
    val runner = remember(env) { BnmActionRunner(env) }
    var resultText by remember(page.id) { mutableStateOf("") }
    var resultOk by remember(page.id) { mutableStateOf(true) }

    fun runActions(actions: List<BnmAction>) {
        if (actions.isEmpty()) return
        val steps = runner.run(actions)
        resultText = steps.joinToString("\n") { it.message }
        resultOk = steps.all { it.success }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BnmPageIntro(
            eyebrow = page.group,
            title = page.title,
            subtitle = page.pageTitle.ifBlank { null }
        )
        if (resultText.isNotBlank()) {
            BnmInfoBanner(
                text = resultText,
                type = if (resultOk) BnmBannerType.SUCCESS else BnmBannerType.WARNING
            )
        }
        page.blocks.forEach { block ->
            when (block) {
                is BnmUiBlock.Heading -> BnmSectionTitle(block.text)

                is BnmUiBlock.Note -> Text(
                    text = runner.resolveTemplate(block.text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                is BnmUiBlock.Button -> BnmPanelCard {
                    BnmSettingRow(
                        title = runner.resolveTemplate(block.text),
                        subtitle = block.subtitle.ifBlank { null }.let { it?.let(runner::resolveTemplate) },
                        onClick = { runActions(block.actions) }
                    ) {
                        if (block.detail.isNotBlank()) BnmStatusBadge(text = block.detail, active = true)
                    }
                }

                is BnmUiBlock.ListBlock -> {
                    BnmPanelCard(eyebrow = null, title = block.title.ifBlank { null }) {
                        BnmListGroup {
                            block.items.forEach { item ->
                                BnmSettingRow(
                                    title = runner.resolveTemplate(item.text),
                                    subtitle = item.subtitle.ifBlank { null },
                                    onClick = { runActions(item.actions) }
                                ) {
                                    if (item.detail.isNotBlank()) BnmStatusBadge(text = item.detail, active = true)
                                }
                            }
                        }
                    }
                }

                is BnmUiBlock.Nav -> BnmPanelCard {
                    BnmNavigationRow(
                        title = runner.resolveTemplate(block.text),
                        subtitle = block.subtitle.ifBlank { null },
                        onClick = { runActions(listOf(BnmAction.Navigate(block.route))) }
                    )
                }

                is BnmUiBlock.DynamicText -> BnmPanelCard(title = block.title.ifBlank { null }) {
                    Text(
                        text = runner.resolveTemplate(block.template),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                is BnmUiBlock.Toggle -> {
                    var checked by remember(block.key) {
                        mutableStateOf(env.getPref(block.key).ifBlank { block.defaultValue.toString() } == "true")
                    }
                    BnmPanelCard {
                        BnmSettingRow(title = block.title, subtitle = block.subtitle.ifBlank { null }) {
                            Switch(
                                checked = checked,
                                onCheckedChange = { next ->
                                    checked = next
                                    env.setPref(block.key, next.toString())
                                    runActions(if (next) block.onEnable else block.onDisable)
                                }
                            )
                        }
                    }
                }

                is BnmUiBlock.Input -> {
                    var value by remember(block.key) {
                        mutableStateOf(env.getPref(block.key).ifBlank { block.defaultValue })
                    }
                    BnmPanelCard {
                        BnmSettingRow(title = block.title, subtitle = block.subtitle.ifBlank { null }) {}
                        OutlinedTextField(
                            value = value,
                            onValueChange = { text ->
                                value = if (block.numeric) text.filter { it.isDigit() || it == '-' } else text
                                env.setPref(block.key, value)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp),
                            singleLine = true
                        )
                    }
                }

                is BnmUiBlock.Choice -> {
                    var selected by remember(block.key) {
                        mutableStateOf(env.getPref(block.key).ifBlank { block.defaultValue })
                    }
                    BnmPanelCard {
                        BnmSettingRow(title = block.title, subtitle = block.subtitle.ifBlank { null }) {}
                        BnmChoiceChipRow(
                            options = block.options,
                            selectedKey = selected,
                            onSelect = { key ->
                                selected = key
                                env.setPref(block.key, key)
                            }
                        )
                    }
                }
            }
        }
        if (page.blocks.isEmpty()) {
            BnmInfoBanner("这个页面还没有配置任何块")
        }
    }
}

/** 宿主没提供动作环境时的兜底：只提示，不崩 */
private object MissingEnvironment : BnmActionEnvironment {
    private const val MESSAGE = "宿主还没提供动作执行环境，请重启 App 或检查插件内核"

    override fun getPref(key: String): String = ""

    override fun setPref(key: String, value: String) = Unit

    override fun toast(message: String) = Unit

    override fun navigate(routeId: String): Boolean = false

    override fun copyText(label: String, text: String) = Unit

    override fun openUrl(url: String): Boolean = false

    override fun runCommand(command: String): String = MESSAGE

    override fun runBct(presetTitle: String, content: String): String = MESSAGE

    override fun sendKey(keyName: String): String = MESSAGE

    override fun runCustomAction(name: String, args: String): String? = null
}
