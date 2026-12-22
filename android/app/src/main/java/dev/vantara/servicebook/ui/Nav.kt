package dev.vantara.servicebook.ui

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.vantara.servicebook.data.Keys

/** Route helpers. Variant keys travel in their file form ("B0D-B0DAF_B0F-B0FBM"). */
object Routes {
    const val HOME = "home"
    const val SCAN = "scan"
    const val DOWNLOADS = "downloads"
    fun vin(vin: String) = "vin/${Uri.encode(vin)}"
    fun model(ldp: String) = "model/$ldp"
    fun variant(ldp: String, key: String) = "variant/$ldp/${Keys.toFile(key)}"
    fun docs(ldp: String, key: String, fct: String) = "docs/$ldp/${Keys.toFile(key)}/$fct"
    fun search(ldp: String, key: String) = "search/$ldp/${Keys.toFile(key)}"
    const val WM = "wm"
    fun wmMake(slug: String, name: String) = "wm/make/$slug/${Uri.encode(name)}"
    fun wmModel(path: String, name: String) = "wm/model/${Uri.encode(path)}/${Uri.encode(name)}"
    fun wmRead(path: String) = "wm/read/${Uri.encode(path)}"
    /** [rep]: a diagram number to highlight when the document opens (from the parts search). */
    fun doc(ldp: String, key: String, ref: String, rep: String = "") =
        "doc/$ldp/${Keys.toFile(key)}/${Uri.encode(ref)}" + (if (rep.isNotEmpty()) "?rep=${Uri.encode(rep)}" else "")
    fun history(vin: String) = "history/${Uri.encode(vin)}"
    fun service(vin: String, id: String) = "service/${Uri.encode(vin)}/${Uri.encode(id)}"
}

@Composable
fun AppNav() {
    val nav = rememberNavController()
    val context = LocalContext.current
    val docWeb = remember { DocWeb(context) }
    val wmWeb = remember { WmWeb(context) }
    CompositionLocalProvider(LocalDocWeb provides docWeb, LocalWmWeb provides wmWeb) { Graph(nav) }
}

@Composable
private fun Graph(nav: NavHostController) {
    NavHost(nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { HomeScreen(nav) }
        composable(Routes.SCAN) {
            ScanScreen(onBack = { nav.popBackStack() }, onVin = { vin ->
                nav.popBackStack()
                nav.navigate(Routes.vin(vin))
            })
        }
        composable(Routes.DOWNLOADS) { DownloadsScreen(onBack = { nav.popBackStack() }) }
        composable("vin/{vin}") { VinScreen(nav, Uri.decode(it.arguments?.getString("vin") ?: "")) }
        composable("model/{ldp}") { ModelScreen(nav, it.arguments?.getString("ldp") ?: "") }
        composable("variant/{ldp}/{key}") {
            VariantScreen(nav, it.arguments?.getString("ldp") ?: "", Keys.fromFile(it.arguments?.getString("key") ?: "default"))
        }
        composable("docs/{ldp}/{key}/{fct}") {
            val a = it.arguments!!
            DocListScreen(nav, a.getString("ldp")!!, Keys.fromFile(a.getString("key")!!), a.getString("fct")!!)
        }
        composable(Routes.WM) { WmHomeScreen(nav) }
        composable("wm/make/{slug}/{name}") {
            val a = it.arguments!!
            WmMakeScreen(nav, a.getString("slug")!!, Uri.decode(a.getString("name")!!))
        }
        composable("wm/model/{path}/{name}") {
            val a = it.arguments!!
            WmModelScreen(nav, Uri.decode(a.getString("path")!!), Uri.decode(a.getString("name")!!))
        }
        composable("wm/read/{path}") { WmReaderScreen(nav, Uri.decode(it.arguments!!.getString("path")!!)) }
        composable("search/{ldp}/{key}") {
            val a = it.arguments!!
            SearchScreen(nav, a.getString("ldp")!!, Keys.fromFile(a.getString("key")!!))
        }
        composable("history/{vin}") { ServiceHistoryScreen(nav, Uri.decode(it.arguments?.getString("vin") ?: "")) }
        composable("service/{vin}/{id}") {
            val a = it.arguments!!
            ServiceEditScreen(nav, Uri.decode(a.getString("vin")!!), Uri.decode(a.getString("id")!!))
        }
        composable(
            "doc/{ldp}/{key}/{ref}?rep={rep}",
            arguments = listOf(navArgument("rep") { type = NavType.StringType; defaultValue = "" }),
        ) {
            val a = it.arguments!!
            DocScreen(nav, a.getString("ldp")!!, Keys.fromFile(a.getString("key")!!), Uri.decode(a.getString("ref")!!), a.getString("rep").orEmpty())
        }
    }
}

fun NavHostController.home() { popBackStack(Routes.HOME, inclusive = false) }
