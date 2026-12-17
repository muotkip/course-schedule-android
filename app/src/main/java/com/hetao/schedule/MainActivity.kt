package com.hetao.schedule

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.hetao.schedule.reminder.ReminderScheduler
import com.hetao.schedule.ui.edit.CourseEditScreen
import com.hetao.schedule.ui.edit.CourseEditViewModel
import com.hetao.schedule.ui.home.ScheduleScreen
import com.hetao.schedule.ui.home.ScheduleViewModel
import com.hetao.schedule.ui.importflow.ImportScreen
import com.hetao.schedule.ui.importflow.ImportViewModel
import com.hetao.schedule.ui.settings.SettingsScreen
import com.hetao.schedule.ui.settings.SettingsViewModel
import com.hetao.schedule.ui.term.TermManageScreen
import com.hetao.schedule.ui.term.TermManageViewModel
import com.hetao.schedule.ui.theme.CourseTableTheme
import com.hetao.schedule.ui.time.TimeEditScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // 边到边:让课表页的渐变一直铺到状态栏/导航栏底下。
        // 不开的话状态栏区域是独立的一条(深色模式下被系统画成纯黑),
        // 和页面渐变之间会有明显色带 —— 也就是"最上面和主题颜色不统一"。
        // 默认的 auto 样式会跟随系统深浅色自动切换状态栏图标明暗。
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            CourseTableTheme {
                AppNav()
            }
        }
    }
}

private object Route {
    const val HOME = "home"
    const val IMPORT = "import"
    const val EDIT = "edit/{courseId}"
    const val TERMS = "terms"
    const val SETTINGS = "settings"
    const val TIMES = "times"
}

@Composable
private fun AppNav() {
    val context = LocalContext.current
    val app = context.applicationContext as ScheduleApp
    val navController = rememberNavController()

    var permissionGranted by remember { mutableStateOf(hasNotifPermission(context)) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permissionGranted = granted
        if (granted) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                ReminderScheduler.reschedule(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !permissionGranted) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                ReminderScheduler.reschedule(context)
            }
        }
    }

    NavHost(navController = navController, startDestination = Route.HOME) {

        composable(Route.HOME) {
            val vm: ScheduleViewModel = viewModel(
                factory = ScheduleViewModel.factory(app.repository, app.settings)
            )
            ScheduleScreen(
                viewModel = vm,
                onAddCourse = { navController.navigate("edit/0") },
                onEditCourse = { id -> navController.navigate("edit/$id") },
                onImport = { navController.navigate(Route.IMPORT) },
                onManageTerms = { navController.navigate(Route.TERMS) },
                onSettings = { navController.navigate(Route.SETTINGS) },
                onEditTimes = { navController.navigate(Route.TIMES) }
            )
        }

        composable(Route.IMPORT) {
            val vm: ImportViewModel = viewModel(factory = ImportViewModel.factory(app))
            ImportScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onImported = {
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        ReminderScheduler.reschedule(context)
                    }
                    navController.popBackStack()
                }
            )
        }

        composable(
            Route.EDIT,
            arguments = listOf(navArgument("courseId") { type = NavType.LongType })
        ) { entry ->
            val id = entry.arguments?.getLong("courseId") ?: 0L
            val vm: CourseEditViewModel = viewModel(factory = CourseEditViewModel.factory(app))
            CourseEditScreen(
                courseId = id,
                viewModel = vm,
                onBack = {
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                        ReminderScheduler.reschedule(context)
                    }
                    navController.popBackStack()
                }
            )
        }

        composable(Route.TERMS) {
            val vm: TermManageViewModel = viewModel(factory = TermManageViewModel.factory(app))
            TermManageScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Route.SETTINGS) {
            val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(app))
            SettingsScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() },
                onEditTimes = { navController.navigate(Route.TIMES) }
            )
        }

        composable(Route.TIMES) {
            val vm: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(app))
            TimeEditScreen(viewModel = vm, onBack = { navController.popBackStack() })
        }
    }
}

private fun hasNotifPermission(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
}
