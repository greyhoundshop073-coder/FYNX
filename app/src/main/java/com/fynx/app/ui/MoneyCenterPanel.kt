package com.fynx.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private data class MoneySection(val key: String, val title: String, val description: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
fun MoneyCenterPanel() {
    val context = LocalContext.current
    var selectedTool by remember { mutableStateOf<String?>(null) }
    val sections = listOf(
        MoneySection("Wallet", "FYNX Wallet", "View your wallet balance, payment activity and future withdrawal options", Icons.Default.AccountBalanceWallet),
        MoneySection("Planner", "Money Planner", "Track income and expenses, set budgets, save toward goals and plan recurring costs", Icons.Default.CalendarMonth),
        MoneySection("Dashboard", "Money Dashboard", "Balances, income, expenses and your overall money picture", Icons.Default.Dashboard),
        MoneySection("Transfer", "Transfer Records", "Record a planned transfer; this does not move real money", Icons.Default.SwapHoriz),
        MoneySection("Bills", "Bills & Payments", "Bills, payment reminders and due amounts", Icons.Default.ReceiptLong),
        MoneySection("Transactions", "Transactions", "Your recorded money activity", Icons.Default.History),
        MoneySection("Accounts", "Accounts & Wallets", "Keep your tracked cash, bank and wallet accounts together", Icons.Default.AccountBalance),
        MoneySection("Budget", "Budget Planner", "Budgets and spending limits", Icons.Default.PieChart),
        MoneySection("Savings", "Savings Goals", "Targets and savings progress", Icons.Default.Savings),
        MoneySection("Subscriptions", "Subscriptions", "Recurring payments and subscriptions", Icons.Default.Autorenew),
        MoneySection("Receipts", "Receipts & Expenses", "Receipts and expense records", Icons.Default.ReceiptLong),
        MoneySection("Insights", "Money Insights", "Patterns and useful financial summaries", Icons.Default.BarChart),
        MoneySection("Spending Insights", "Spending Insights", "Where your money is going", Icons.Default.TrendingUp),
        MoneySection("Alerts", "Money Alerts", "Important money warnings and reminders", Icons.Default.Notifications),
        MoneySection("Vault", "Local Money Lock (Demo)", "A UI-only lock; it does not secure stored financial data", Icons.Default.Lock),
        MoneySection("Currency", "Currency Converter", "Convert between currencies", Icons.Default.CurrencyExchange)
    )

    BackHandler(enabled = selectedTool != null) { selectedTool = null }

    if (selectedTool != null) {
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick = { selectedTool = null }) { Text("← Money Center") }
            when (selectedTool) {
                "Wallet" -> FynxBuyerWalletPanel()
                "Planner" -> MoneyPlannerPanel()
                "Dashboard" -> MoneyToolsPanel()
                "Transfer" -> FynxMoneyTransferPanel()
                "Bills" -> BillsPaymentPanel()
                "Transactions" -> TransactionHistoryPanel()
                "Accounts" -> AccountsWalletsPanel()
                "Budget" -> BudgetPlannerPanel()
                "Savings" -> SavingsGoalsPanel()
                "Subscriptions" -> SubscriptionsPanel()
                "Receipts" -> ReceiptsExpensePanel()
                "Insights" -> MoneyInsightsPanel()
                "Spending Insights" -> {
                    val transactions = FynxMoneyStore.loadTransactions(context)
                    SpendingInsightsPanel(
                        income = transactions.filter { it.type == "Income" }.sumOf { it.amount },
                        expenses = transactions.filter { it.type == "Expense" }.sumOf { it.amount }
                    )
                }
                "Alerts" -> MoneyAlertsPanel()
                "Vault" -> SecureMoneyVaultPanel()
                "Currency" -> CurrencyConverterPanel()
            }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)) {
        items(sections, key = { it.key }) { section ->
            Card(
                onClick = { selectedTool = section.key },
                modifier = Modifier.fillMaxWidth(),
                shape = FynxDesign.CardShape,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                ) {
                    Surface(
                        modifier = Modifier.size(44.dp),
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                            Icon(
                                section.icon,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(section.title, style = MaterialTheme.typography.titleMedium)
                        Text(section.description, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}