import unittest

import check_orders as c


class CheckOrdersTest(unittest.TestCase):
    def setUp(self):
        self.good = {
            c.ADAPTER: 'const val LOCKED = true\nval x = "submitOrder"; val y = "DEMO"\n',
            c.ORDERS + "OrderModels.kt": 'enum class TradeMode(val label: String) {\n    PAPER("Paper"),\n    DEMO("Demo");\n}\n',
            c.CONTROLLER: "import com.fot.core.p23.omega.orders.OrderDesk\nact { desk.send(t) }\n",
            c.SECTION: "FotButton(orders::send)\n",
            "core/x/src/main/kotlin/A.kt": "// submitOrder is only named in this comment\nval a = 1\n",
        }

    def with_(self, path, text):
        return c.problems({**self.good, path: text})

    def test_the_intended_shape_passes(self):
        self.assertEqual([], c.problems(self.good))

    def test_an_order_call_elsewhere_is_found_also_in_a_string(self):
        self.assertEqual(1, len(self.with_("core/x/src/main/kotlin/B.kt", 'val m = "submitOrder"\n')))
        self.assertEqual(1, len(self.with_("core/x/src/main/kotlin/B.kt", 'val u = "https://api.binance.com/api/v3/order"\n')))

    def test_an_ai_tool_that_reaches_the_desk_is_found(self):
        self.assertTrue(self.with_("core/p23/src/main/kotlin/com/fot/core/p23/qx/agent/FotAgentTools.kt", "import com.fot.core.p23.omega.orders.OrderDesk\n"))
        self.assertTrue(self.with_(c.UI + "MasterAiScreen.kt", "controller.orders.send()\n"))

    def test_an_unlocked_or_opened_adapter_is_found(self):
        self.assertTrue(self.with_(c.ADAPTER, 'const val LOCKED = false\nval y = "DEMO"\n'))
        self.assertTrue(self.with_(c.ADAPTER, 'const val LOCKED = true\n'))
        self.assertTrue(self.with_(c.CONTROLLER, "val b = JForexDemoBroker(sdk, prices)\n"))

    def test_a_mode_for_real_money_is_found(self):
        self.assertTrue(self.with_(c.ORDERS + "OrderModels.kt", 'enum class TradeMode(val label: String) {\n    PAPER("Paper"),\n    DEMO("Demo"),\n    REAL("Real");\n}\n'))

    def test_the_place_of_a_problem_is_named(self):
        self.assertIn("B.kt:3:", self.with_("core/x/src/main/kotlin/B.kt", '/* two\nlines */\nval m = "placeOrder"\n')[0])


if __name__ == "__main__":
    unittest.main()
