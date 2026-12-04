package com.pda.app.mystats

import kotlinx.serialization.json.Json

/** 跟 NetworkModule.provideJson() 保持一致。 */
val statsTestJson = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

/** 照后端 DailyThroughputResponse 的真实形状写的样例（字段多于 PDA 用到的）。 */
const val THROUGHPUT_JSON = """
{"from":"2026-12-03T00:00:00","to":"2026-12-03T23:59:59","previousFrom":"2026-12-02T00:00:00","previousTo":"2026-12-02T23:59:59",
 "granularity":"hour",
 "summary":[{"stage":"Dock","current":4,"previous":1,"delta":3,"deltaPct":300.0},
            {"stage":"Receiving","current":31,"previous":0,"delta":31,"deltaPct":null},
            {"stage":"Inspection","current":9,"previous":0,"delta":9,"deltaPct":null}],
 "outbound":{"shipped":0,"scrapped":0,"returned":0},
 "trend":[{"bucket":"2026-12-03T08:00:00","counts":{"Dock":1,"Receiving":0}},
          {"bucket":"2026-12-03T09:00:00","counts":{"Dock":0,"Receiving":12}}],
 "operators":[{"actorKey":"U:abc","actor":"Kyle","counts":{"Receiving":31},"total":31}],
 "customers":[{"customerId":7,"customer":"Pecron","counts":{"Dock":2,"Receiving":5},"total":7,"customerCode":"UF00106"},
              {"customerId":null,"customer":null,"counts":{"Dock":2},"total":2,"customerCode":null}]}
"""

const val DETAILS_JSON = """
{"total":40,"page":1,"pageSize":3,
 "items":[{"at":"2026-12-03T10:42:13.517","stage":"Receiving","eventType":null,"actor":"Kyle","label":null,
           "serialNumber":"SN123","trackingNumber":"1Z999AA10123456784","sku":"E1500-US","customer":"Pecron",
           "quantity":1,"fromStatus":null,"toStatus":null,"warehouse":"FBD","place":null,"note":null},
          {"at":"2026-12-03T10:40:00","stage":"Receiving","serialNumber":"","sku":null,"customer":null}]}
"""
