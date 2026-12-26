package com.zhaoyao.lightledger.i18n

/** v1.32 新增文案：通知监听真实连接状态与重连提示（小米 / 澎湃 OS 不自动 requestRebind） */
internal val V132_MAP: Map<AppLanguage, Map<String, String>> = mapOf(
    AppLanguage.EN to mapOf(
        "已开启 · 通知监听未连接" to "On · Notification listener disconnected",
        "🟡 通知使用权已开，但通知监听服务当前未连接：请在下方打开系统设置，把轻记的「通知使用权」关掉再打开一次" to "🟡 Notification access is on, but the listener service is not connected: open system settings below and toggle LightLedger’s “Notification access” off and on again",
        "小米 / 红米 / 澎湃 OS 提示：请到系统设置把轻记的「通知使用权」关掉再打开一次（系统会重新绑定监听）；并确认轻记已开启自启动、省电策略为「无限制」。" to "Xiaomi / Redmi / HyperOS tip: in system settings, turn LightLedger’s “Notification access” off and on again so the system rebinds the listener; also enable Autostart and set Battery saver to “No restrictions”.",
        "覆盖安装或系统清理后台后可能出现这种情况：打开系统设置把轻记的「通知使用权」关掉再打开一次即可重新连接。" to "This can happen after an in-place update or when the system clears background apps: open system settings and toggle LightLedger’s “Notification access” off and on again to reconnect.",
        "打开通知使用权设置（把轻记关掉再打开一次）" to "Open Notification access settings (toggle LightLedger off & on)",
    ),
    AppLanguage.KO to mapOf(
        "已开启 · 通知监听未连接" to "켜짐 · 알림 리스너 연결 안 됨",
        "🟡 通知使用权已开，但通知监听服务当前未连接：请在下方打开系统设置，把轻记的「通知使用权」关掉再打开一次" to "🟡 알림 접근 권한은 켜져 있지만 알림 리스너 서비스가 연결되지 않았습니다. 아래에서 시스템 설정을 열고 LightLedger의 ‘알림 접근’을 껐다가 다시 켜세요",
        "小米 / 红米 / 澎湃 OS 提示：请到系统设置把轻记的「通知使用权」关掉再打开一次（系统会重新绑定监听）；并确认轻记已开启自启动、省电策略为「无限制」。" to "샤오미/레드미/HyperOS 안내: 시스템 설정에서 LightLedger의 ‘알림 접근’을 껐다가 다시 켜면 시스템이 리스너를 다시 연결합니다. 자동 시작을 켜고 배터리 절전을 ‘제한 없음’으로 설정하세요.",
        "覆盖安装或系统清理后台后可能出现这种情况：打开系统设置把轻记的「通知使用权」关掉再打开一次即可重新连接。" to "덮어쓰기 설치 후나 시스템이 백그라운드 앱을 정리한 뒤 이럴 수 있습니다. 시스템 설정에서 LightLedger의 ‘알림 접근’을 껐다가 다시 켜면 재연결됩니다.",
        "打开通知使用权设置（把轻记关掉再打开一次）" to "알림 접근 설정 열기(LightLedger 껐다가 켜기)",
    ),
    AppLanguage.JA to mapOf(
        "已开启 · 通知监听未连接" to "オン · 通知リスナー未接続",
        "🟡 通知使用权已开，但通知监听服务当前未连接：请在下方打开系统设置，把轻记的「通知使用权」关掉再打开一次" to "🟡 通知へのアクセスはオンですが、通知リスナーサービスが接続されていません。下のシステム設定を開き、LightLedger の「通知へのアクセス」をオフ→オンにし直してください",
        "小米 / 红米 / 澎湃 OS 提示：请到系统设置把轻记的「通知使用权」关掉再打开一次（系统会重新绑定监听）；并确认轻记已开启自启动、省电策略为「无限制」。" to "Xiaomi / Redmi / HyperOS のヒント：システム設定で LightLedger の「通知へのアクセス」をオフ→オンにし直すとリスナーが再バインドされます。自動起動をオン、省電力設定を「制限なし」にしてください。",
        "覆盖安装或系统清理后台后可能出现这种情况：打开系统设置把轻记的「通知使用权」关掉再打开一次即可重新连接。" to "上書きインストール後やシステムがバックグラウンドアプリを整理した後に起こることがあります。システム設定で LightLedger の「通知へのアクセス」をオフ→オンにし直すと再接続します。",
        "打开通知使用权设置（把轻记关掉再打开一次）" to "通知へのアクセス設定を開く（LightLedger をオフ→オン）",
    ),
    AppLanguage.RU to mapOf(
        "已开启 · 通知监听未连接" to "Вкл. · Слушатель уведомлений не подключён",
        "🟡 通知使用权已开，但通知监听服务当前未连接：请在下方打开系统设置，把轻记的「通知使用权」关掉再打开一次" to "🟡 Доступ к уведомлениям включён, но служба слушателя не подключена: откройте настройки системы ниже и выключите и снова включите «Доступ к уведомлениям» для LightLedger",
        "小米 / 红米 / 澎湃 OS 提示：请到系统设置把轻记的「通知使用权」关掉再打开一次（系统会重新绑定监听）；并确认轻记已开启自启动、省电策略为「无限制」。" to "Совет для Xiaomi / Redmi / HyperOS: в настройках системы выключите и снова включите «Доступ к уведомлениям» для LightLedger, чтобы система перепривязала слушатель; также включите автозапуск и режим энергосбережения «Без ограничений».",
        "覆盖安装或系统清理后台后可能出现这种情况：打开系统设置把轻记的「通知使用权」关掉再打开一次即可重新连接。" to "Это может случиться после обновления поверх старой версии или очистки фоновых приложений системой: откройте настройки и выключите/включите «Доступ к уведомлениям» для LightLedger.",
        "打开通知使用权设置（把轻记关掉再打开一次）" to "Открыть доступ к уведомлениям (выкл./вкл. LightLedger)",
    ),
    AppLanguage.FR to mapOf(
        "已开启 · 通知监听未连接" to "Activé · Écouteur de notifications déconnecté",
        "🟡 通知使用权已开，但通知监听服务当前未连接：请在下方打开系统设置，把轻记的「通知使用权」关掉再打开一次" to "🟡 L’accès aux notifications est activé, mais le service d’écoute n’est pas connecté : ouvrez les paramètres système ci-dessous et désactivez puis réactivez « Accès aux notifications » pour LightLedger",
        "小米 / 红米 / 澎湃 OS 提示：请到系统设置把轻记的「通知使用权」关掉再打开一次（系统会重新绑定监听）；并确认轻记已开启自启动、省电策略为「无限制」。" to "Astuce Xiaomi / Redmi / HyperOS : dans les paramètres système, désactivez puis réactivez « Accès aux notifications » pour LightLedger afin que le système relie à nouveau l’écouteur ; activez aussi le démarrage automatique et réglez l’économie de batterie sur « Aucune restriction ».",
        "覆盖安装或系统清理后台后可能出现这种情况：打开系统设置把轻记的「通知使用权」关掉再打开一次即可重新连接。" to "Cela peut arriver après une mise à jour ou quand le système nettoie les applications en arrière-plan : ouvrez les paramètres système et désactivez puis réactivez « Accès aux notifications » pour LightLedger.",
        "打开通知使用权设置（把轻记关掉再打开一次）" to "Ouvrir les paramètres d’accès aux notifications (désactiver/réactiver LightLedger)",
    ),
)