package com.zhaoyao.lightledger.i18n

/** v1.40 新增文案：自动补漏默认关闭、补漏时核对商户名 */
internal val V140_MAP: Map<AppLanguage, Map<String, String>> = mapOf(
    AppLanguage.EN to mapOf(
        "默认关闭：只有打开这个开关后才会自动补漏（打开轻记 / 通知监听恢复时，每 30 分钟最多一次，刚有未识别的支付通知时 2 分钟后提前一次）；关闭时只有手动点下方「一键补漏最近账单」才会启动。只读当前屏幕文字，不点任何账单详情、不支付、不转账。" to
            "Off by default: auto catch-up runs only after you turn this switch on (at most once every 30 minutes when opening LightLedger or when the notification listener reconnects; 2 minutes later if an unparsed payment notification arrives). When off, catch-up starts only when you tap “One-tap catch-up” below. It only reads text on the current screen — never opens bill details, pays or transfers.",
        "补漏只把列表屏幕上真实出现、且账本里没有的流水写入；同一笔会自动跳过，不会重复记账；补漏时会顺便核对商户名（乱码、错字、被误认成「商户消费 / 一卡通 / 转账」等）并自动修正；全程不点开账单详情、不点支付 / 转账。" to
            "Catch-up only saves transactions that actually appear on the list screen and are not in the ledger yet; duplicates are skipped. It also verifies merchant names (garbled text, OCR typos, or labels misread as “Merchant purchase / Card / Transfer”) and fixes them automatically. It never opens bill details or taps Pay / Transfer.",
        "已停止补漏。需要时仍可手动点「一键补漏最近账单」；自动补漏开关保持你原来的设置。" to
            "Catch-up stopped. You can still tap “One-tap catch-up” whenever needed; the auto catch-up switch keeps your setting.",
    ),
    AppLanguage.KO to mapOf(
        "默认关闭：只有打开这个开关后才会自动补漏（打开轻记 / 通知监听恢复时，每 30 分钟最多一次，刚有未识别的支付通知时 2 分钟后提前一次）；关闭时只有手动点下方「一键补漏最近账单」才会启动。只读当前屏幕文字，不点任何账单详情、不支付、不转账。" to
            "기본 꺼짐: 이 스위치를 켠 경우에만 자동 누락 보완이 실행됩니다(라이트레저를 열거나 알림 리스너가 다시 연결될 때 최대 30분에 한 번, 해석되지 않은 결제 알림이 도착하면 2분 후 한 번 더). 꺼져 있을 때는 아래 「원클릭 누락 보완」을 직접 눌러야 시작됩니다. 현재 화면의 글자만 읽으며 청구서 상세를 열거나 결제·이체하지 않습니다.",
        "补漏只把列表屏幕上真实出现、且账本里没有的流水写入；同一笔会自动跳过，不会重复记账；补漏时会顺便核对商户名（乱码、错字、被误认成「商户消费 / 一卡通 / 转账」等）并自动修正；全程不点开账单详情、不点支付 / 转账。" to
            "누락 보완은 목록 화면에 실제로 표시되고 장부에 없는 거래만 저장합니다. 같은 거래는 자동으로 건너뛰어 중복 기록하지 않으며, 누락 보완 시 상호명(깨진 글자, 오타, “商户消费 / 一卡通 / 转账” 등으로 잘못 인식된 이름)을 함께 확인해 자동으로 수정합니다. 청구서 상세를 열거나 결제·이체를 누르지 않습니다.",
        "已停止补漏。需要时仍可手动点「一键补漏最近账单」；自动补漏开关保持你原来的设置。" to
            "누락 보완을 중지했습니다. 필요할 때 「원클릭 누락 보완」을 다시 누를 수 있으며, 자동 누락 보완 스위치는 기존 설정을 유지합니다.",
    ),
    AppLanguage.JA to mapOf(
        "默认关闭：只有打开这个开关后才会自动补漏（打开轻记 / 通知监听恢复时，每 30 分钟最多一次，刚有未识别的支付通知时 2 分钟后提前一次）；关闭时只有手动点下方「一键补漏最近账单」才会启动。只读当前屏幕文字，不点任何账单详情、不支付、不转账。" to
            "既定はオフ：このスイッチをオンにしたときだけ自動補完が実行されます（LightLedger を開いたとき／通知リスナー復帰時に最大30分に1回、未解析の支払い通知があれば2分後に追加）。オフのときは下の「ワンタップ補完」を手動で押したときだけ起動します。現在の画面の文字だけを読み、明細を開いたり支払い・送金したりしません。",
        "补漏只把列表屏幕上真实出现、且账本里没有的流水写入；同一笔会自动跳过，不会重复记账；补漏时会顺便核对商户名（乱码、错字、被误认成「商户消费 / 一卡通 / 转账」等）并自动修正；全程不点开账单详情、不点支付 / 转账。" to
            "補完は一覧画面に実際に表示され、家計簿にまだない取引だけを保存します。同じ取引は自動でスキップして重複記録しません。補完時に店舗名（文字化け、誤字、「商户消费 / 一卡通 / 转账」などと誤認識された名称）も確認して自動修正します。明細を開いたり支払い・送金を押したりすることはありません。",
        "已停止补漏。需要时仍可手动点「一键补漏最近账单」；自动补漏开关保持你原来的设置。" to
            "補完を停止しました。必要に応じて「ワンタップ補完」を再度押せます。自動補完スイッチは元の設定のままです。",
    ),
    AppLanguage.RU to mapOf(
        "默认关闭：只有打开这个开关后才会自动补漏（打开轻记 / 通知监听恢复时，每 30 分钟最多一次，刚有未识别的支付通知时 2 分钟后提前一次）；关闭时只有手动点下方「一键补漏最近账单」才会启动。只读当前屏幕文字，不点任何账单详情、不支付、不转账。" to
            "По умолчанию выключено: автодозаполнение запускается только после включения этого переключателя (не чаще раза в 30 минут при открытии LightLedger или восстановлении доступа к уведомлениям; ещё раз через 2 минуты при нераспознанном платёжном уведомлении). Когда выключено, запуск только по нажатию «Дозаполнить» ниже. Приложение только читает текст на экране — не открывает детали, не платит и не переводит.",
        "补漏只把列表屏幕上真实出现、且账本里没有的流水写入；同一笔会自动跳过，不会重复记账；补漏时会顺便核对商户名（乱码、错字、被误认成「商户消费 / 一卡通 / 转账」等）并自动修正；全程不点开账单详情、不点支付 / 转账。" to
            "Дозаполнение сохраняет только операции, реально показанные в списке и отсутствующие в журнале; повторы пропускаются. Во время дозаполнения также проверяются названия магазинов (искажённые символы, опечатки, ошибочно распознанные как «商户消费 / 一卡通 / 转账» и т. п.) и автоматически исправляются. Детали операций не открываются, кнопки оплаты и перевода не нажимаются.",
        "已停止补漏。需要时仍可手动点「一键补漏最近账单」；自动补漏开关保持你原来的设置。" to
            "Дозаполнение остановлено. При необходимости снова нажмите «Дозаполнить»; переключатель автодозаполнения остаётся в прежнем положении.",
    ),
    AppLanguage.FR to mapOf(
        "默认关闭：只有打开这个开关后才会自动补漏（打开轻记 / 通知监听恢复时，每 30 分钟最多一次，刚有未识别的支付通知时 2 分钟后提前一次）；关闭时只有手动点下方「一键补漏最近账单」才会启动。只读当前屏幕文字，不点任何账单详情、不支付、不转账。" to
            "Désactivé par défaut : le rattrapage auto ne s’exécute qu’après activation de cet interrupteur (au plus une fois toutes les 30 minutes à l’ouverture de LightLedger ou à la reconnexion de l’écouteur de notifications ; 2 minutes plus tard si une notification de paiement non analysée arrive). Désactivé, il ne démarre qu’en appuyant sur « Rattrapage en un clic » ci-dessous. Lecture seule du texte à l’écran — aucun détail ouvert, aucun paiement ni virement.",
        "补漏只把列表屏幕上真实出现、且账本里没有的流水写入；同一笔会自动跳过，不会重复记账；补漏时会顺便核对商户名（乱码、错字、被误认成「商户消费 / 一卡通 / 转账」等）并自动修正；全程不点开账单详情、不点支付 / 转账。" to
            "Le rattrapage n’enregistre que les opérations réellement affichées dans la liste et absentes du journal ; les doublons sont ignorés. Il vérifie aussi les noms de commerçants (texte illisible, fautes de reconnaissance, libellés pris à tort pour « 商户消费 / 一卡通 / 转账 », etc.) et les corrige automatiquement. Aucun détail n’est ouvert, aucun paiement ni virement n’est touché.",
        "已停止补漏。需要时仍可手动点「一键补漏最近账单」；自动补漏开关保持你原来的设置。" to
            "Rattrapage arrêté. Vous pouvez appuyer à nouveau sur « Rattrapage en un clic » si besoin ; l’interrupteur de rattrapage auto conserve votre réglage.",
    ),
)