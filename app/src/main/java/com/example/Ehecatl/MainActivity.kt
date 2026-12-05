package com.example.Ehecatl

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.Period


// =========================================================================
//                        AQUÍ EMPIEZA EL CÓDIGO HOST
//      (En esta versión conectada, 1..4 viven en Supabase ehecatl-api
//       y las imágenes se guardan en Cloudflare R2 ehecatl-imagenes)
// =========================================================================

// -------------------------------------------------------------------------
// AQUÍ EMPIEZA 1: HOST BASE          (Vive en Supabase: tablas y utilidades)
// AQUÍ EMPIEZA 2: HOST BASE INTERNA  (Vive en Supabase: limpiarVencidos y filtros)
// AQUÍ EMPIEZA 3: HOST ABCDEF        (Vive en Supabase: login, registrar, visitante, estado)
// AQUÍ EMPIEZA 4: HOST AFUERA        (Edge Function ehecatl-api + Cloudflare R2)
// -------------------------------------------------------------------------


// =========================================================================
//                        AQUÍ EMPIEZA EL CÓDIGO APP
// =========================================================================

// -------------------------------------------------------------------------
// AQUÍ EMPIEZA 5: LLAMAR A SUPABASE
// (Puente HTTP que pide y manda todo a Supabase ehecatl-api y baja imágenes de R2)
// -------------------------------------------------------------------------

private const val SUPABASE_URL = "https://lzxqbzehnzazecrwndyl.supabase.co"
private const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable_BJnMbTy7CsyGg1chLn1mig_PWgjyUlf"

// 5.1 Modelos de datos recibidos desde la API en la nube (ayuda de IA en sintaxis)
data class UsuarioApp(
    val id: Int,
    val nombre: String,
    val contraseña: String,
    val rol: String,
    val edad: Int?,
    val clasificacionEdad: String,
    val tipoEmpleado: String,
    val edadDetallada: String,
    val fechaVencimiento: String?
)

data class HojaApp(
    val id: Int,
    val codigo: String,
    val contenido: String,
    val imagenUrl: String?
)

data class SeccionApp(
    val id: Int,
    val nombre: String,
    val visible: Boolean,
    val esDonaciones: Boolean,
    val mostrarEnMenu: Boolean,
    val hojas: List<HojaApp>
)

data class EstadoApp(
    val secciones: List<SeccionApp>,
    val empleados: List<UsuarioApp>,
    val totalAdultos: Int,
    val totalTemporales: Int,
    val hayHistorial: Boolean
)

// 5.2 Conversión de respuestas JSON a colecciones y objetos (ayuda de IA en sintaxis)
private fun JSONObject.textoNulo(campo: String): String? =
    if (isNull(campo)) null else optString(campo).takeIf { it.isNotBlank() && it != "null" }

private fun parseUsuarioApp(obj: JSONObject, claveEnRam: String = ""): UsuarioApp {
    val edadVal = if (obj.isNull("edad")) null else obj.optInt("edad")
    return UsuarioApp(
        id = obj.optInt("id", 0),
        nombre = obj.optString("nombre", ""),
        contraseña = claveEnRam,
        rol = obj.optString("rol", "USUARIO"),
        edad = edadVal,
        clasificacionEdad = obj.optString("clasificacion_edad", "Menor"),
        tipoEmpleado = obj.optString("tipo_empleado", "Permanente"),
        edadDetallada = obj.optString("edad_detallada", "No registrada"),
        fechaVencimiento = obj.textoNulo("fecha_vencimiento")
    )
}

private fun parseSeccionesApp(arr: JSONArray?): List<SeccionApp> {
    if (arr == null) return emptyList()
    val lista = mutableListOf<SeccionApp>()
    for (i in 0 until arr.length()) {
        val s = arr.getJSONObject(i)
        val hojasArr = s.optJSONArray("hojas")
        val hojas = mutableListOf<HojaApp>()
        if (hojasArr != null) {
            for (j in 0 until hojasArr.length()) {
                val h = hojasArr.getJSONObject(j)
                hojas.add(HojaApp(h.optInt("id", 0), h.optString("codigo", "${i}_${j}"), h.optString("contenido", ""), h.textoNulo("imagen_url")))
            }
        }
        lista.add(SeccionApp(s.optInt("id", 0), s.optString("nombre", ""), s.optBoolean("visible", true), s.optBoolean("es_donaciones", false), s.optBoolean("mostrar_en_menu", true), hojas))
    }
    return lista
}

// 5.3 Petición HTTP asíncrona en hilo secundario (Dispatchers.IO) con manejo de excepciones
suspend fun llamarHost(payload: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
    try {
        val url = URL("$SUPABASE_URL/functions/v1/ehecatl-api")
        val con = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
        }
        con.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val stream = if (con.responseCode in 200..299) con.inputStream else con.errorStream
        val texto = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        con.disconnect()
        JSONObject(texto)
    } catch (e: Exception) {
        null
    }
}

// Descarga binaria de imágenes alojadas en Cloudflare R2 (ayuda de IA en sintaxis)
suspend fun descargarImagenHost(urlStr: String): ByteArray? = withContext(Dispatchers.IO) {
    try {
        val con = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
        }
        val bytes = con.inputStream.use { it.readBytes() }
        con.disconnect()
        bytes
    } catch (e: Exception) {
        null
    }
}

// 5.4 Operaciones de red hacia ehecatl-api (sincronización con la nube)
suspend fun traerHoraRealNube(): String {
    val res = llamarHost(JSONObject().put("accion", "hora"))
    return res?.optString("hora", "Sin conexión") ?: "Sin conexión"
}

suspend fun entrarComoVisitanteNube(): Pair<UsuarioApp, List<SeccionApp>>? {
    val res = llamarHost(JSONObject().put("accion", "visitante")) ?: return null
    if (!res.optBoolean("ok", false)) return null
    val userObj = res.optJSONObject("usuario") ?: return null
    return Pair(parseUsuarioApp(userObj), parseSeccionesApp(res.optJSONArray("secciones")))
}

suspend fun iniciarSesionNube(nombre: String, contraseña: String): Pair<UsuarioApp, List<SeccionApp>>? {
    val res = llamarHost(JSONObject().put("accion", "login").put("nombre", nombre.trim()).put("contrasena", contraseña.trim())) ?: return null
    if (!res.optBoolean("ok", false)) return null
    val userObj = res.optJSONObject("usuario") ?: return null
    return Pair(parseUsuarioApp(userObj, contraseña.trim()), parseSeccionesApp(res.optJSONArray("secciones")))
}

suspend fun registrarUsuarioNube(nombre: String, contraseña: String, fechaTexto: String): Pair<UsuarioApp, List<SeccionApp>>? {
    val fechaNormalizada = parsearFechaFlexible(fechaTexto)?.toString() ?: return null
    val res = llamarHost(JSONObject().put("accion", "registrar").put("nombre", nombre.trim()).put("contrasena", contraseña.trim()).put("fechaNacimiento", fechaNormalizada)) ?: return null
    if (!res.optBoolean("ok", false)) return null
    val userObj = res.optJSONObject("usuario") ?: return null
    return Pair(parseUsuarioApp(userObj, contraseña.trim()), parseSeccionesApp(res.optJSONArray("secciones")))
}

suspend fun traerEstadoNube(actor: UsuarioApp): EstadoApp? {
    val res = llamarHost(JSONObject().put("accion", "estado").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña)) ?: return null
    if (!res.optBoolean("ok", false)) return null
    val empsArr = res.optJSONArray("empleados")
    val emps = mutableListOf<UsuarioApp>()
    if (empsArr != null) {
        for (i in 0 until empsArr.length()) emps.add(parseUsuarioApp(empsArr.getJSONObject(i)))
    }
    return EstadoApp(parseSeccionesApp(res.optJSONArray("secciones")), emps, res.optInt("totalAdultos", 0), res.optInt("totalTemporales", 0), res.optBoolean("hayHistorial", false))
}

// Validación previa de campos y fechas (edad y vencimiento futuro) antes de enviar a Supabase
suspend fun crearEmpleadoNube(actor: UsuarioApp, nombre: String, contraseña: String, fechaNac: String, esTemporal: Boolean, fechaVen: String): String? {
    val nombreLimpio = nombre.trim()
    val claveLimpia = contraseña.trim()
    if (nombreLimpio.isBlank()) return "Escribe un nombre"
    if (claveLimpia.isBlank()) return "Escribe una contraseña"

    val fechaNacParsed = parsearFechaFlexible(fechaNac) ?: return "Fecha de nacimiento inválida (usa AAAA-MM-DD)"
    val edad = calcularEdad(fechaNacParsed)
    if (edad == null || edad < 15) return "La edad debe estar entre 15 y 125 años"

    val fechaVenNormalizada = if (esTemporal) {
        val f = parsearFechaFlexible(fechaVen) ?: return "Fecha de vencimiento inválida (usa AAAA-MM-DD)"
        val hoy = LocalDate.now()
        if (!f.isAfter(hoy)) return "El vencimiento debe ser posterior a hoy ($hoy)"
        f.toString()
    } else ""

    val res = llamarHost(
        JSONObject().put("accion", "crear_empleado").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña)
            .put("nombre", nombreLimpio).put("contrasena", claveLimpia).put("fechaNacimiento", fechaNacParsed.toString())
            .put("esTemporal", esTemporal).put("fechaVencimiento", fechaVenNormalizada)
    ) ?: return "Sin conexión con Supabase"

    return if (res.optBoolean("ok", false)) null else res.optString("error", "No se pudo guardar en Supabase")
}

suspend fun eliminarEmpleadoNube(actor: UsuarioApp, id: Int): Boolean =
    llamarHost(JSONObject().put("accion", "eliminar_empleado").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña).put("id", id))?.optBoolean("ok", false) == true

suspend fun agregarSeccionNube(actor: UsuarioApp, nombre: String, esDonaciones: Boolean): Boolean =
    llamarHost(JSONObject().put("accion", "agregar_seccion").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña).put("nombre", nombre.trim()).put("esDonaciones", esDonaciones))?.optBoolean("ok", false) == true

suspend fun eliminarSeccionNube(actor: UsuarioApp, id: Int): Boolean =
    llamarHost(JSONObject().put("accion", "eliminar_seccion").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña).put("id", id))?.optBoolean("ok", false) == true

suspend fun cambiarVisibilidadNube(actor: UsuarioApp, id: Int): Boolean =
    llamarHost(JSONObject().put("accion", "cambiar_visibilidad").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña).put("id", id))?.optBoolean("ok", false) == true

suspend fun moverSeccionNube(actor: UsuarioApp, id: Int, subir: Boolean): Boolean =
    llamarHost(JSONObject().put("accion", "mover_seccion").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña).put("id", id).put("subir", subir))?.optBoolean("ok", false) == true

suspend fun agregarHojaNube(actor: UsuarioApp, seccionId: Int, contenido: String, bytes: ByteArray?): Boolean {
    val b64 = bytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
    return llamarHost(
        JSONObject().put("accion", "agregar_hoja").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña)
            .put("seccionId", seccionId).put("contenido", contenido.trim()).put("imagenBase64", b64 ?: JSONObject.NULL)
    )?.optBoolean("ok", false) == true
}

suspend fun eliminarHojaNube(actor: UsuarioApp, seccionId: Int, hojaId: Int): Boolean =
    llamarHost(JSONObject().put("accion", "eliminar_hoja").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña).put("seccionId", seccionId).put("hojaId", hojaId))?.optBoolean("ok", false) == true

suspend fun moverHojaNube(actor: UsuarioApp, seccionId: Int, indiceActual: Int, nuevoIndice: Int): Boolean =
    llamarHost(JSONObject().put("accion", "mover_hoja").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña).put("seccionId", seccionId).put("indiceActual", indiceActual).put("nuevoIndice", nuevoIndice))?.optBoolean("ok", false) == true

suspend fun deshacerEmpleadoNube(actor: UsuarioApp): Boolean =
    llamarHost(JSONObject().put("accion", "deshacer_empleado").put("actorNombre", actor.nombre).put("actorContrasena", actor.contraseña))?.optBoolean("ok", false) == true

// 5.5 Persistencia local con Room (SQLite): entidades, DAOs CRUD y base de datos
@Entity(tableName = "sesion_local")
data class SesionLocalEntity(
    @PrimaryKey val rowId: Int = 1,
    val usuarioId: Int,
    val nombre: String,
    val contrasena: String,
    val rol: String,
    val edad: Int?,
    val clasificacionEdad: String,
    val tipoEmpleado: String,
    val edadDetallada: String,
    val fechaVencimiento: String?
)

@Entity(tableName = "borradores_campos")
data class BorradorCampoEntity(
    @PrimaryKey val clave: String,
    val campo1: String = "",
    val campo2: String = "",
    val campo3: String = "",
    val campo4: String = "",
    val flag: Boolean = false
)

// DAO de sesión activa: lectura, inserción, actualización y eliminación local
@Dao
interface SesionDao {
    @Query("SELECT * FROM sesion_local WHERE rowId = 1 LIMIT 1")
    suspend fun obtenerSesion(): SesionLocalEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertar(sesion: SesionLocalEntity)
    @Update
    suspend fun actualizar(sesion: SesionLocalEntity)
    @Delete
    suspend fun borrar(sesion: SesionLocalEntity)
}

// DAO de borradores y preferencia de tema guardados en SQLite
@Dao
interface BorradorDao {
    @Query("SELECT * FROM borradores_campos WHERE clave = :clave LIMIT 1")
    suspend fun obtener(clave: String): BorradorCampoEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertar(borrador: BorradorCampoEntity)
    @Update
    suspend fun actualizar(borrador: BorradorCampoEntity)
    @Delete
    suspend fun borrar(borrador: BorradorCampoEntity)
}

// Instancia singleton de RoomDatabase para almacenamiento SQLite en el dispositivo
@Database(entities = [SesionLocalEntity::class, BorradorCampoEntity::class], version = 1, exportSchema = false)
abstract class EhecatlDatabase : RoomDatabase() {
    abstract fun sesionDao(): SesionDao
    abstract fun borradorDao(): BorradorDao

    companion object {
        @Volatile private var INSTANCE: EhecatlDatabase? = null
        fun obtener(context: Context): EhecatlDatabase = INSTANCE ?: synchronized(this) {
            Room.databaseBuilder(context.applicationContext, EhecatlDatabase::class.java, "ehecatl_local.db")
                .build().also { INSTANCE = it }
        }
    }
}


// -------------------------------------------------------------------------
// AQUÍ EMPIEZA 6: APP BASE (RECURSOS VISUALES, FECHAS Y COMPRESIÓN)
// -------------------------------------------------------------------------

val FondoEhecatl = Color(0xFFFDFF9E)
val AcentoEhecatl = Color(0xFF837CE5)
val FondoAzulPastel = Color(0xFFC9C4FF) // Prueba 0xFFB8C4FF, 0xFFB3D9FF o 0xFFC9C4FF
val RojoAccesible = Color(0xFFC62828)

// Tema intercambiable amarillo pastel ↔ azul pastel con alto contraste en negro
@Composable
fun EhecatlTheme(temaAzul: Boolean, content: @Composable () -> Unit) {
    val esquema = if (temaAzul) {
        lightColorScheme(
            primary = FondoEhecatl, onPrimary = Color.Black,
            background = FondoAzulPastel, onBackground = Color.Black,
            surface = Color.White, onSurface = Color.Black,
            secondaryContainer = Color(0xFFE8ECFF), surfaceVariant = Color(0xFFD5DCFF),
            onSurfaceVariant = Color.Black, error = RojoAccesible
        )
    } else {
        lightColorScheme(
            primary = AcentoEhecatl, onPrimary = Color.Black,
            background = FondoEhecatl, onBackground = Color.Black,
            surface = Color.White, onSurface = Color.Black,
            secondaryContainer = Color(0xFFD1C4E9), surfaceVariant = Color(0xFFE0E0E0),
            onSurfaceVariant = Color.Black, error = RojoAccesible
        )
    }
    MaterialTheme(colorScheme = esquema, content = content)
}

// Helper de colores para campos de texto adaptados al tema activo
@Composable
private fun coloresCampo(sobreTarjeta: Boolean = false) = OutlinedTextFieldDefaults.colors(
    focusedTextColor = if (sobreTarjeta) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onBackground,
    unfocusedTextColor = if (sobreTarjeta) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onBackground,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = if (sobreTarjeta) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onBackground
)

// 6.1 Interfaz para saludo personalizado en panel de administración
interface Saludo {
    fun saludar(nombre: String): String
}

// 6.2 Validación de edad (máximo 125 años) con manejo de excepciones y retorno null seguro
fun calcularEdad(fechaNacimiento: LocalDate, hoy: LocalDate = LocalDate.now()): Int? = try {
    require(!fechaNacimiento.isAfter(hoy)) { "Fecha futura" }
    val edad = Period.between(fechaNacimiento, hoy).years
    require(edad <= 125) { "Edad mayor a 125 años" }
    edad
} catch (e: IllegalArgumentException) {
    null
}

// Conversión flexible de texto de fecha a LocalDate (ayuda de IA en sintaxis)
fun parsearFechaFlexible(texto: String): LocalDate? {
    val partes = texto.trim().replace("/", "-").split("-")
    if (partes.size != 3) return null
    return try {
        val p0 = partes[0].toInt(); val p1 = partes[1].toInt(); val p2 = partes[2].toInt()
        when {
            partes[0].length == 4 -> LocalDate.of(p0, p1, p2)
            partes[2].length == 4 -> LocalDate.of(p2, p1, p0)
            else -> null
        }
    } catch (e: Exception) {
        null
    }
}

// 6.3 Escalado y compresión JPEG de imagen seleccionada en galería (ayuda de IA en sintaxis)
fun comprimirImagen(context: Context, uri: Uri): ByteArray? = try {
    val stream = context.contentResolver.openInputStream(uri)
    val original = stream?.let { BitmapFactory.decodeStream(it) }
    stream?.close()
    if (original == null) null else {
        val escalada = if (original.width > 1080) {
            Bitmap.createScaledBitmap(original, 1080, (original.height * 1080f / original.width).toInt(), true)
        } else original
        ByteArrayOutputStream().also { escalada.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
    }
} catch (e: Exception) {
    null
}


// -------------------------------------------------------------------------
// AQUÍ EMPIEZA 7: APP BASE INTERNA (ViewModel con estados, corrutinas y Room)
// -------------------------------------------------------------------------
class EhecatlViewModel(application: Application) : AndroidViewModel(application) {
    private val db = EhecatlDatabase.obtener(application)
    private val sesionDao = db.sesionDao()
    private val borradorDao = db.borradorDao()

    // Estados observables de sesión, tema, listas y contadores que sobreviven a rotaciones
    var empleados by mutableStateOf<List<UsuarioApp>>(emptyList()); private set
    var totalAdultos by mutableIntStateOf(0); private set
    var totalTemporales by mutableIntStateOf(0); private set
    var secciones by mutableStateOf<List<SeccionApp>>(emptyList()); private set
    var hayHistorialNube by mutableStateOf(false); private set
    var horaReal by mutableStateOf("Cargando..."); private set
    var sesion by mutableStateOf<UsuarioApp?>(null); private set
    var temaAzul by mutableStateOf<Boolean?>(null); private set
    var sesionVerificada by mutableStateOf(false); private set

    // Al iniciar el ViewModel, restaura sesión y preferencia de tema desde Room
    init {
        viewModelScope.launch {
            temaAzul = borradorDao.obtener("tema_app")?.flag
            sesionDao.obtenerSesion()?.let { g ->
                val u = UsuarioApp(g.usuarioId, g.nombre, g.contrasena, g.rol, g.edad, g.clasificacionEdad, g.tipoEmpleado, g.edadDetallada, g.fechaVencimiento)
                sesion = u
                if (u.rol == "VISITANTE") refrescarLecturaVisitante() else refrescar(u)
            }
            sesionVerificada = true
            horaReal = traerHoraRealNube()
        }
    }

    fun cambiarTema(azul: Boolean) {
        temaAzul = azul
        guardarBorrador("tema_app", flag = azul)
    }

    private suspend fun guardarSesionLocal(u: UsuarioApp) {
        val entidad = SesionLocalEntity(1, u.id, u.nombre, u.contraseña, u.rol, u.edad, u.clasificacionEdad, u.tipoEmpleado, u.edadDetallada, u.fechaVencimiento)
        if (sesionDao.obtenerSesion() != null) sesionDao.actualizar(entidad) else sesionDao.insertar(entidad)
    }

    fun refrescar(actor: UsuarioApp) {
        viewModelScope.launch {
            traerEstadoNube(actor)?.let { estado ->
                secciones = estado.secciones; empleados = estado.empleados
                totalAdultos = estado.totalAdultos; totalTemporales = estado.totalTemporales
                hayHistorialNube = estado.hayHistorial
            }
        }
    }

    suspend fun entrarComoVisitante(): Boolean {
        val res = entrarComoVisitanteNube() ?: return false
        sesion = res.first; secciones = res.second; guardarSesionLocal(res.first)
        return true
    }

    suspend fun iniciarSesion(nombre: String, contraseña: String): Boolean {
        val res = iniciarSesionNube(nombre, contraseña) ?: return false
        sesion = res.first; secciones = res.second; guardarSesionLocal(res.first)
        if (res.first.rol == "ADMIN") refrescar(res.first)
        return true
    }

    suspend fun registrarUsuario(nombre: String, contraseña: String, fechaTexto: String): Boolean {
        val res = registrarUsuarioNube(nombre, contraseña, fechaTexto) ?: return false
        sesion = res.first; secciones = res.second; guardarSesionLocal(res.first); borrarBorrador("registro")
        return true
    }

    // Al cerrar sesión se borra la cuenta local, manteniendo la preferencia de tema en Room
    fun cerrarSesion() {
        sesion = null; empleados = emptyList(); totalAdultos = 0; totalTemporales = 0
        secciones = emptyList(); hayHistorialNube = false
        viewModelScope.launch { sesionDao.obtenerSesion()?.let { sesionDao.borrar(it) } }
    }

    fun refrescarLecturaVisitante() {
        viewModelScope.launch { entrarComoVisitanteNube()?.let { (_, secs) -> secciones = secs } }
    }

    // Gestión de borradores y preferencias en SQLite (leer, guardar/actualizar y eliminar)
    suspend fun cargarBorrador(clave: String): BorradorCampoEntity? = borradorDao.obtener(clave)

    fun guardarBorrador(clave: String, c1: String = "", c2: String = "", c3: String = "", c4: String = "", flag: Boolean = false) {
        viewModelScope.launch {
            val entidad = BorradorCampoEntity(clave, c1, c2, c3, c4, flag)
            if (borradorDao.obtener(clave) != null) borradorDao.actualizar(entidad) else borradorDao.insertar(entidad)
        }
    }

    fun borrarBorrador(clave: String) {
        viewModelScope.launch { borradorDao.obtener(clave)?.let { borradorDao.borrar(it) } }
    }
}


class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 7.1 Objeto anónimo que implementa la interfaz de saludo
        val saludoPersonalizado = object : Saludo {
            override fun saludar(nombre: String): String = "¡Hola, $nombre!"
        }

        // 7.2 Conexión de la interfaz Compose con el ViewModel y el controlador de navegación
        setContent {
            val scope = rememberCoroutineScope()
            val vm: EhecatlViewModel = viewModel()
            val navController = rememberNavController()
            val backStackEntry by navController.currentBackStackEntryAsState()
            val rutaActual = backStackEntry?.destination?.route ?: "b"
            val temaAzulActivo = vm.temaAzul ?: isSystemInDarkTheme()

            EhecatlTheme(temaAzul = temaAzulActivo) {
                val nombreSaludo = "Administrador"
                val admin = vm.sesion

                if (!vm.sesionVerificada) {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                } else {
                    val rutaInicial = remember { if (vm.sesion != null) "e" else "b" }

                    // ---------------------------------------------------------
                    // AQUÍ EMPIEZA 8: APP ABCDEF CON NavController (ADENTRO DE MainActivity)
                    // ---------------------------------------------------------
                    Box(modifier = Modifier.fillMaxSize()) {

                        // Grafo de navegación declarativa con rutas por pantalla y argumentos
                        NavHost(navController = navController, startDestination = rutaInicial) {
                            // 8 b: Menú de entrada; Visitar llama a entrarComoVisitanteNube()
                            composable("b") {
                                PantallaCaracol(
                                    onRegistrar = { navController.navigate("c") },
                                    onIniciar = { navController.navigate("d") },
                                    onVisitar = {
                                        val ok = vm.entrarComoVisitante()
                                        if (ok) navController.navigate("e") { popUpTo("b") { inclusive = true } }
                                        ok
                                    }
                                )
                            }

                            // 8 c: Registro en Supabase con recuperación de borrador local
                            composable("c") {
                                MenuRegistrar(
                                    onCargarBorrador = { vm.cargarBorrador("registro") },
                                    onGuardarBorrador = { n, c, f -> vm.guardarBorrador("registro", n, c, f) },
                                    onRegistrar = { nombre, contraseña, fechaTexto ->
                                        val ok = vm.registrarUsuario(nombre, contraseña, fechaTexto)
                                        if (ok) navController.navigate("e") { popUpTo("b") { inclusive = true } }
                                        ok
                                    }
                                )
                            }

                            // 8 d: Inicio de sesión en Supabase
                            composable("d") {
                                MenuIniciar(
                                    onIniciar = { nombre, contraseña ->
                                        val ok = vm.iniciarSesion(nombre, contraseña)
                                        if (ok) navController.navigate("e") { popUpTo("b") { inclusive = true } }
                                        ok
                                    }
                                )
                            }

                            // 8 e: Menú principal según rol; llama a 9 e MenuInicio
                            composable("e") {
                                if (admin == null) {
                                    LaunchedEffect(Unit) { navController.navigate("b") { popUpTo(0) { inclusive = true } } }
                                } else {
                                    MenuInicio(
                                        usuario = admin,
                                        secciones = vm.secciones,
                                        onAdmin = { vm.refrescar(admin); navController.navigate("f_admin") },
                                        onEmpleos = { vm.refrescar(admin); navController.navigate("f_empleos") },
                                        onSecciones = { vm.refrescar(admin); navController.navigate("f_secciones") },
                                        onVisibilidad = { vm.refrescar(admin); navController.navigate("f_visibilidad") },
                                        onUsuario = { vm.refrescar(admin); navController.navigate("f_contenidos") },
                                        onAbrirSeccion = { id ->
                                            if (admin.rol == "VISITANTE") vm.refrescarLecturaVisitante() else vm.refrescar(admin)
                                            navController.navigate("f_lectura/$id")
                                        },
                                        onSalir = {
                                            vm.cerrarSesion()
                                            navController.navigate("b") { popUpTo(0) { inclusive = true } }
                                        }
                                    )
                                }
                            }

                            // 8 f (1): Vista de solo lectura con argumento de sección
                            composable("f_lectura/{seccionId}", arguments = listOf(navArgument("seccionId") { type = NavType.IntType })) { entry ->
                                PantallaLecturaSeccion(vm.secciones, entry.arguments?.getInt("seccionId") ?: -1)
                            }

                            // 8 f (2): Sala de Gestor de Contenidos (sube imágenes a R2 vía ehecatl-api)
                            composable("f_contenidos") {
                                if (admin != null) {
                                    PantallaUsuario(
                                        usuario = admin,
                                        secciones = vm.secciones,
                                        hayHistorial = vm.hayHistorialNube,
                                        onCargarBorrador = { vm.cargarBorrador("contenido") },
                                        onGuardarBorrador = { texto -> vm.guardarBorrador("contenido", texto) },
                                        onAgregarHoja = { seccionId, contenido, bytes ->
                                            scope.launch { agregarHojaNube(admin, seccionId, contenido, bytes); vm.borrarBorrador("contenido"); vm.refrescar(admin) }
                                        },
                                        onEliminarHoja = { seccionId, indiceHoja ->
                                            vm.secciones.firstOrNull { it.id == seccionId }?.hojas?.getOrNull(indiceHoja)?.id?.let { hojaId ->
                                                scope.launch { eliminarHojaNube(admin, seccionId, hojaId); vm.refrescar(admin) }
                                            }
                                        },
                                        onMoverHoja = { seccionId, indiceActual, nuevoIndice ->
                                            scope.launch { moverHojaNube(admin, seccionId, indiceActual, nuevoIndice); vm.refrescar(admin) }
                                        },
                                        onDeshacer = { scope.launch { deshacerEmpleadoNube(admin); vm.refrescar(admin) } }
                                    )
                                }
                            }

                            // 8 f (3): Sala de Gestor de Empleos (Fijo y Temporal en Supabase)
                            composable("f_empleos") {
                                if (admin != null) {
                                    PantallaEmpleos(
                                        empleados = vm.empleados,
                                        onCargarBorrador = { vm.cargarBorrador("empleo") },
                                        onGuardarBorrador = { n, c, fn, fv, temp -> vm.guardarBorrador("empleo", n, c, fn, fv, temp) },
                                        onCrear = { nombre, contraseña, fechaNac, esTemporal, fechaVen ->
                                            crearEmpleadoNube(admin, nombre, contraseña, fechaNac, esTemporal, fechaVen).also { msg ->
                                                if (msg == null) { vm.borrarBorrador("empleo"); vm.refrescar(admin) }
                                            }
                                        },
                                        onEliminar = { id -> scope.launch { eliminarEmpleadoNube(admin, id); vm.refrescar(admin) } }
                                    )
                                }
                            }

                            // 8 f (4): Sala de Gestor de Secciones
                            composable("f_secciones") {
                                if (admin != null) {
                                    PantallaSecciones(
                                        secciones = vm.secciones,
                                        onAgregar = { nombre, esDonaciones -> agregarSeccionNube(admin, nombre, esDonaciones).also { if (it) vm.refrescar(admin) } },
                                        onEliminar = { id -> scope.launch { eliminarSeccionNube(admin, id); vm.refrescar(admin) } }
                                    )
                                }
                            }

                            // 8 f (5): Sala de Gestor de Visibilidad
                            composable("f_visibilidad") {
                                if (admin != null) {
                                    PantallaVisibilidad(
                                        secciones = vm.secciones,
                                        onCambiarVisibilidad = { id -> scope.launch { cambiarVisibilidadNube(admin, id); vm.refrescar(admin) } },
                                        onMover = { indice, subir ->
                                            vm.secciones.getOrNull(indice)?.id?.let { secId ->
                                                scope.launch { moverSeccionNube(admin, secId, subir); vm.refrescar(admin) }
                                            }
                                        }
                                    )
                                }
                            }

                            // 8 f (6): Sala de Gestor de Empleados (Admin)
                            composable("f_admin") {
                                PantallaAdminEmpleados(vm.empleados, vm.horaReal, vm.totalAdultos, vm.totalTemporales, saludoPersonalizado.saludar(nombreSaludo))
                            }
                        }

                        // Botón universal de regreso usando la pila de NavController y etiqueta de accesibilidad
                        if (rutaActual != "b" && rutaActual != "e") {
                            Button(
                                onClick = { navController.popBackStack() },
                                modifier = Modifier.align(Alignment.TopStart).padding(top = 40.dp, start = 16.dp).semantics { contentDescription = "Regresar a la pantalla anterior" },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                            ) { Text("←") }
                        }

                        // Switch persistente en lo más alto del menú para alternar amarillo ↔ azul
                        if (rutaActual != "f_lectura/{seccionId}") {
                            Row(
                                modifier = Modifier.align(Alignment.TopEnd).padding(top = 36.dp, end = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(if (temaAzulActivo) "☾" else "☀", color = MaterialTheme.colorScheme.onBackground)
                                Spacer(modifier = Modifier.width(6.dp))
                                Switch(
                                    checked = temaAzulActivo,
                                    onCheckedChange = { vm.cambiarTema(it) },
                                    modifier = Modifier.semantics { contentDescription = "Cambiar tema entre amarillo y azul" }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}


// -------------------------------------------------------------------------
// AQUÍ EMPIEZA 9: APP ABCDEF (AFUERA DE MainActivity)
// -------------------------------------------------------------------------

// Carga asíncrona de imagen remota con indicador de progreso y respaldo ante error (ayuda de IA en sintaxis)
@Composable
fun ImagenDesdeUrl(url: String, descripcion: String, modifier: Modifier) {
    var bmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    var fallo by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url) {
        fallo = false
        val bytes = descargarImagenHost(url)
        if (bytes != null) {
            bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp == null) fallo = true
        } else fallo = true
    }

    if (bmp != null) {
        Image(bitmap = bmp!!.asImageBitmap(), contentDescription = descripcion.ifBlank { "Imagen de contenido" }, modifier = modifier)
    } else if (fallo) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) { Text("No se pudo cargar la imagen", color = MaterialTheme.colorScheme.error) }
    } else {
        Box(modifier = modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    }
}

// 9 b: Menú de entrada (logo + Registrar / Iniciar / Visitar)
@Composable
fun PantallaCaracol(onRegistrar: () -> Unit, onIniciar: () -> Unit, onVisitar: suspend () -> Boolean) {
    val scope = rememberCoroutineScope()
    var cargando by remember { mutableStateOf(false) }
    val btnCol = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(52.dp))
        Column(modifier = Modifier.widthIn(max = 460.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painter = painterResource(id = R.drawable.vezz_personajes_eca), contentDescription = "Mascota Caracol de Ehecatl", modifier = Modifier.size(200.dp))
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onRegistrar, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Registrar") }
            Spacer(modifier = Modifier.height(12.dp))
            Button(onClick = onIniciar, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Iniciar") }
            Spacer(modifier = Modifier.height(12.dp))
            Button(enabled = !cargando, onClick = { scope.launch { cargando = true; onVisitar(); cargando = false } }, modifier = Modifier.fillMaxWidth(), colors = btnCol) {
                Text(if (cargando) "Entrando..." else "Visitar")
            }
        }
    }
}

// 9 c: Formulario de registro con borrador persistente y validación animada (ayuda de IA en sintaxis)
@Composable
fun MenuRegistrar(
    onCargarBorrador: suspend () -> BorradorCampoEntity?,
    onGuardarBorrador: (String, String, String) -> Unit,
    onRegistrar: suspend (String, String, String) -> Boolean
) {
    val scope = rememberCoroutineScope()
    var nombre by remember { mutableStateOf("") }
    var contraseña by remember { mutableStateOf("") }
    var fechaTexto by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var cargando by remember { mutableStateOf(false) }

    // Restaura los campos escritos previamente desde Room al entrar a la pantalla
    LaunchedEffect(Unit) {
        onCargarBorrador()?.let { b -> nombre = b.campo1; contraseña = b.campo2; fechaTexto = b.campo3 }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(52.dp))
        Column(modifier = Modifier.widthIn(max = 460.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painter = painterResource(id = R.drawable.vezz_personajes_eca), contentDescription = "Mascota Caracol de Ehecatl", modifier = Modifier.size(180.dp))
            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(value = nombre, onValueChange = { nombre = it; error = false; onGuardarBorrador(nombre, contraseña, fechaTexto) }, label = { Text("Usuario") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(value = contraseña, onValueChange = { contraseña = it; error = false; onGuardarBorrador(nombre, contraseña, fechaTexto) }, label = { Text("Contraseña") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(value = fechaTexto, onValueChange = { fechaTexto = it; error = false; onGuardarBorrador(nombre, contraseña, fechaTexto) }, label = { Text("Fecha (AAAA-MM-DD)") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
            Spacer(modifier = Modifier.height(12.dp))

            Button(
                enabled = !cargando,
                onClick = { scope.launch { cargando = true; error = !onRegistrar(nombre, contraseña, fechaTexto); cargando = false } },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
            ) { Text(if (cargando) "Registrando..." else "Registrar") }

            // Mensaje de validación con transición de visibilidad
            AnimatedVisibility(visible = error) {
                Text("Datos no válidos (usa AAAA-MM-DD, 4 a 125 años)", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

// 9 d: Inicio de sesión en la nube (ayuda de IA en sintaxis)
@Composable
fun MenuIniciar(onIniciar: suspend (String, String) -> Boolean) {
    val scope = rememberCoroutineScope()
    var nombre by remember { mutableStateOf("") }
    var contraseña by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var cargando by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(52.dp))
        Column(modifier = Modifier.widthIn(max = 460.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painter = painterResource(id = R.drawable.vezz_personajes_eca), contentDescription = "Mascota Caracol de Ehecatl", modifier = Modifier.size(180.dp))
            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(value = nombre, onValueChange = { nombre = it; error = false }, label = { Text("Usuario") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(value = contraseña, onValueChange = { contraseña = it; error = false }, label = { Text("Contraseña") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
            Spacer(modifier = Modifier.height(12.dp))

            Button(
                enabled = !cargando,
                onClick = { scope.launch { cargando = true; error = !onIniciar(nombre, contraseña); cargando = false } },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
            ) { Text(if (cargando) "Iniciando..." else "Iniciar") }

            AnimatedVisibility(visible = error) {
                Text("Usuario o contraseña incorrectos", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

// 9 e: Menú principal filtrado por rol mediante función lambda (filter)
@Composable
fun MenuInicio(
    usuario: UsuarioApp?, secciones: List<SeccionApp>,
    onAdmin: () -> Unit, onEmpleos: () -> Unit, onSecciones: () -> Unit,
    onVisibilidad: () -> Unit, onUsuario: () -> Unit, onAbrirSeccion: (Int) -> Unit, onSalir: () -> Unit
) {
    val rol = usuario?.rol
    val seccionesMenu = secciones.filter { it.mostrarEnMenu }
    val btnCol = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(52.dp))
        Column(modifier = Modifier.widthIn(max = 500.dp)) {
            if (rol == "ADMIN") {
                Button(onClick = onAdmin, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Gestor de Trabajadores") }
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onEmpleos, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Gestor de Empleos") }
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onSecciones, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Gestor de Secciones") }
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onVisibilidad, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Gestor de Visibilidad") }
                Spacer(modifier = Modifier.height(12.dp))
            }
            if (rol == "ADMIN" || rol == "EMPLEADO" || rol == "TEMPORAL") {
                Button(onClick = onUsuario, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Gestor de Contenidos") }
                Spacer(modifier = Modifier.height(12.dp))
            }
            seccionesMenu.forEach { sec ->
                Button(onClick = { onAbrirSeccion(sec.id) }, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text(sec.nombre) }
                Spacer(modifier = Modifier.height(12.dp))
            }
            Button(onClick = onSalir, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = RojoAccesible, contentColor = Color.White)) {
                Text("Cerrar Sesión")
            }
        }
    }
}

// 9 f: Sala de Gestor de Contenidos (diseño adaptable, selector de galería y borrador Room)
@Composable
fun PantallaUsuario(
    usuario: UsuarioApp, secciones: List<SeccionApp>, hayHistorial: Boolean,
    onCargarBorrador: suspend () -> BorradorCampoEntity?, onGuardarBorrador: (String) -> Unit,
    onAgregarHoja: (Int, String, ByteArray?) -> Unit, onEliminarHoja: (Int, Int) -> Unit,
    onMoverHoja: (Int, Int, Int) -> Unit, onDeshacer: () -> Unit
) {
    var seccionIdElegida by remember { mutableStateOf<Int?>(null) }
    var contenidoNuevo by remember { mutableStateOf("") }
    var errorHoja by remember { mutableStateOf(false) }
    val indiceLibro = secciones.indexOfFirst { it.id == seccionIdElegida }
    val seccionActual = secciones.getOrNull(indiceLibro)
    val context = LocalContext.current
    var imagenBytesNueva by remember { mutableStateOf<ByteArray?>(null) }
    val selectorImagen = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) { imagenBytesNueva = comprimirImagen(context, uri); errorHoja = false }
    }

    LaunchedEffect(Unit) { onCargarBorrador()?.let { b -> contenidoNuevo = b.campo1 } }

    // Contenedor responsivo que ajusta márgenes y ancho máximo según el tamaño de pantalla
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        val btnCol = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)

        Column(modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).padding(if (maxWidth >= 600.dp) 24.dp else 16.dp)) {
            Spacer(modifier = Modifier.height(52.dp))

            if (seccionActual == null) {
                Text("GESTOR DE CONTENIDOS", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                Text("Hola, ${usuario.nombre}", color = MaterialTheme.colorScheme.onBackground)

                if (usuario.rol == "ADMIN" && hayHistorial) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onDeshacer, modifier = Modifier.fillMaxWidth(), colors = btnCol) { Text("Deshacer última acción de empleado") }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text("Elige un libro (sección):", color = MaterialTheme.colorScheme.onBackground)
                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    items(secciones.withIndex().toList()) { (indice, sec) ->
                        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).animateContentSize()) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text("Libro $indice: ${sec.nombre}")
                                Text("Hojas: ${sec.hojas.size}")
                                Spacer(modifier = Modifier.height(6.dp))
                                Button(onClick = { seccionIdElegida = sec.id }, colors = btnCol) { Text("Abrir") }
                            }
                        }
                    }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        Button(onClick = { seccionIdElegida = null }, colors = btnCol) { Text("← Volver a libros") }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Libro $indiceLibro: ${seccionActual.nombre}", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(value = contenidoNuevo, onValueChange = { contenidoNuevo = it; errorHoja = false; onGuardarBorrador(it) }, isError = errorHoja, label = { Text("Contenido / nombre de imagen") }, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = { selectorImagen.launch("image/*") }, modifier = Modifier.fillMaxWidth(), colors = btnCol) {
                            Text(if (imagenBytesNueva != null) "Imagen lista ✓ (toca para cambiar)" else "Elegir imagen de galería")
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = {
                                if (contenidoNuevo.isNotBlank() || imagenBytesNueva != null) {
                                    onAgregarHoja(seccionActual.id, contenidoNuevo, imagenBytesNueva)
                                    contenidoNuevo = ""; imagenBytesNueva = null; errorHoja = false
                                } else errorHoja = true
                            },
                            modifier = Modifier.fillMaxWidth(), colors = btnCol
                        ) { Text("Agregar hoja") }
                        AnimatedVisibility(visible = errorHoja) { Text("Escribe un texto o elige una imagen", color = MaterialTheme.colorScheme.error) }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    }

                    if (seccionActual.hojas.isEmpty()) {
                        item { Card(modifier = Modifier.fillMaxWidth()) { Column(modifier = Modifier.padding(12.dp)) { Text("Hoja ${indiceLibro}_0"); Text("Espacio 1 (Vacío)") } } }
                    } else {
                        items(seccionActual.hojas.withIndex().toList()) { (indiceHoja, hoja) ->
                            var posNueva by remember(hoja.id) { mutableStateOf("") }
                            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).animateContentSize()) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    if (hoja.imagenUrl != null) {
                                        ImagenDesdeUrl(hoja.imagenUrl, hoja.contenido, Modifier.fillMaxWidth().height(180.dp))
                                        Spacer(modifier = Modifier.height(6.dp))
                                    } else if (seccionActual.esDonaciones && (hoja.contenido == "Donaciones y Patrocinios" || hoja.contenido.isBlank())) {
                                        Image(painterResource(id = R.drawable.donaciones_patrocinios), "Donaciones y Patrocinios", Modifier.fillMaxWidth().height(180.dp))
                                        Spacer(modifier = Modifier.height(6.dp))
                                    }
                                    Text("Hoja ${hoja.codigo}")
                                    Text("Contenido: ${hoja.contenido}")
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedTextField(value = posNueva, onValueChange = { posNueva = it }, label = { Text("Pos (0..${seccionActual.hojas.lastIndex})") }, modifier = Modifier.weight(1f), colors = coloresCampo(sobreTarjeta = true))
                                        Button(onClick = { posNueva.trim().toIntOrNull()?.let { onMoverHoja(seccionActual.id, indiceHoja, it); posNueva = "" } }, colors = btnCol) { Text("Mover") }
                                        Button(onClick = { onEliminarHoja(seccionActual.id, indiceHoja) }, colors = ButtonDefaults.buttonColors(containerColor = RojoAccesible, contentColor = Color.White)) { Text("Eliminar") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 9 f: Sala de Gestor de Empleos (diseño adaptable, borrador Room, gesto deslizar y háptico)
@Composable
fun PantallaEmpleos(
    empleados: List<UsuarioApp>,
    onCargarBorrador: suspend () -> BorradorCampoEntity?,
    onGuardarBorrador: (String, String, String, String, Boolean) -> Unit,
    onCrear: suspend (String, String, String, Boolean, String) -> String?,
    onEliminar: (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var esTemporal by remember { mutableStateOf(false) }
    var nombre by remember { mutableStateOf("") }
    var contraseña by remember { mutableStateOf("") }
    var fechaNac by remember { mutableStateOf("") }
    var fechaVen by remember { mutableStateOf("") }
    var mensajeError by remember { mutableStateOf<String?>(null) }
    var cargando by remember { mutableStateOf(false) }
    var empleadoVer by remember { mutableStateOf<UsuarioApp?>(null) }
    val error = mensajeError != null

    LaunchedEffect(Unit) {
        onCargarBorrador()?.let { b -> nombre = b.campo1; contraseña = b.campo2; fechaNac = b.campo3; fechaVen = b.campo4; esTemporal = b.flag }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        val btnCol = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)

        Column(modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).padding(if (maxWidth >= 600.dp) 24.dp else 16.dp)) {
            Spacer(modifier = Modifier.height(52.dp))

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    Text("GESTOR DE EMPLEOS", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { esTemporal = false; mensajeError = null; onGuardarBorrador(nombre, contraseña, fechaNac, fechaVen, false) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (!esTemporal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (!esTemporal) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) { Text("Fijo") }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { esTemporal = true; mensajeError = null; onGuardarBorrador(nombre, contraseña, fechaNac, fechaVen, true) },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (esTemporal) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = if (esTemporal) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) { Text("Temporal") }
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(value = nombre, onValueChange = { nombre = it; mensajeError = null; onGuardarBorrador(nombre, contraseña, fechaNac, fechaVen, esTemporal) }, label = { Text("Nombre") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
                    OutlinedTextField(value = contraseña, onValueChange = { contraseña = it; mensajeError = null; onGuardarBorrador(nombre, contraseña, fechaNac, fechaVen, esTemporal) }, label = { Text("Contraseña") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
                    OutlinedTextField(value = fechaNac, onValueChange = { fechaNac = it; mensajeError = null; onGuardarBorrador(nombre, contraseña, fechaNac, fechaVen, esTemporal) }, label = { Text("Nacimiento (AAAA-MM-DD)") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
                    AnimatedVisibility(visible = esTemporal) {
                        OutlinedTextField(value = fechaVen, onValueChange = { fechaVen = it; mensajeError = null; onGuardarBorrador(nombre, contraseña, fechaNac, fechaVen, esTemporal) }, label = { Text("Vence el (AAAA-MM-DD)") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
                    }
                    Spacer(modifier = Modifier.height(8.dp))

                    Button(
                        enabled = !cargando,
                        onClick = {
                            scope.launch {
                                cargando = true
                                val msg = onCrear(nombre, contraseña, fechaNac, esTemporal, fechaVen)
                                mensajeError = msg
                                if (msg == null) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    nombre = ""; contraseña = ""; fechaNac = ""; fechaVen = ""
                                }
                                cargando = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(), colors = btnCol
                    ) { Text(if (cargando) "Guardando..." else "Crear empleado") }

                    AnimatedVisibility(visible = error) { Text(mensajeError ?: "", color = MaterialTheme.colorScheme.error) }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                }

                items(empleados, key = { it.id }) { emp ->
                    var borrado by remember(emp.id) { mutableStateOf(false) }

                    // Tarjeta con gesto de deslizamiento horizontal para eliminar y respuesta háptica
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .pointerInput(emp.id) {
                                detectHorizontalDragGestures { _, drag ->
                                    if (drag < -40f && !borrado) {
                                        borrado = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onEliminar(emp.id)
                                    }
                                }
                            }.animateContentSize()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("ID: ${emp.id} - ${emp.nombre}")
                            Text("Edad: ${emp.edadDetallada}")
                            Text("Tipo: ${emp.tipoEmpleado}")
                            if (emp.rol == "TEMPORAL") Text("Vence: ${emp.fechaVencimiento ?: "Sin fecha"}")
                            Spacer(modifier = Modifier.height(6.dp))
                            Row {
                                Button(onClick = { empleadoVer = emp }, colors = btnCol) { Text("Ver") }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(onClick = { onEliminar(emp.id) }, colors = ButtonDefaults.buttonColors(containerColor = RojoAccesible, contentColor = Color.White)) { Text("Eliminar") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (empleadoVer != null) {
        AlertDialog(
            onDismissRequest = { empleadoVer = null },
            title = { Text("Detalle de empleado") },
            text = {
                Column {
                    Text("ID: ${empleadoVer?.id}"); Text("Nombre: ${empleadoVer?.nombre}")
                    Text("Edad: ${empleadoVer?.edadDetallada}"); Text("Tipo: ${empleadoVer?.tipoEmpleado}")
                    if (empleadoVer?.rol == "TEMPORAL") Text("Vence: ${empleadoVer?.fechaVencimiento ?: "Sin fecha"}")
                }
            },
            confirmButton = { Button(onClick = { empleadoVer = null }) { Text("Cerrar") } }
        )
    }
}

// 9 f: Sala de Gestor de Secciones (diseño adaptable, ayuda de IA en sintaxis)
@Composable
fun PantallaSecciones(secciones: List<SeccionApp>, onAgregar: suspend (String, Boolean) -> Boolean, onEliminar: (Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var nombre by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    var cargando by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        val btnCol = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)

        Column(modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).padding(if (maxWidth >= 600.dp) 24.dp else 16.dp)) {
            Spacer(modifier = Modifier.height(52.dp))

            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    Text("GESTOR DE SECCIONES", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(value = nombre, onValueChange = { nombre = it; error = false }, label = { Text("Nombre de sección pública") }, isError = error, modifier = Modifier.fillMaxWidth(), colors = coloresCampo())
                    Spacer(modifier = Modifier.height(8.dp))

                    Button(enabled = !cargando, onClick = { scope.launch { cargando = true; val ok = onAgregar(nombre, false); error = !ok; if (ok) nombre = ""; cargando = false } }, modifier = Modifier.fillMaxWidth(), colors = btnCol) {
                        Text(if (cargando) "Agregando..." else "Agregar sección pública")
                    }
                    if (secciones.none { it.esDonaciones }) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(enabled = !cargando, onClick = { scope.launch { cargando = true; onAgregar("Donaciones y Patrocinios", true); cargando = false } }, modifier = Modifier.fillMaxWidth(), colors = btnCol) {
                            Text("Restaurar Donaciones al final")
                        }
                    }
                    AnimatedVisibility(visible = error) { Text("Escribe un nombre válido", color = MaterialTheme.colorScheme.error) }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                }

                items(secciones.withIndex().toList()) { (indiceLibro, sec) ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).animateContentSize()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Libro $indiceLibro: ${sec.nombre}")
                            Text("Hojas: ${sec.hojas.size}")
                            Spacer(modifier = Modifier.height(6.dp))
                            Button(onClick = { onEliminar(sec.id) }, colors = ButtonDefaults.buttonColors(containerColor = RojoAccesible, contentColor = Color.White)) { Text("Eliminar") }
                        }
                    }
                }
            }
        }
    }
}

// 9 f: Sala de Gestor de Visibilidad (diseño adaptable, ayuda de IA en sintaxis)
@Composable
fun PantallaVisibilidad(secciones: List<SeccionApp>, onCambiarVisibilidad: (Int) -> Unit, onMover: (Int, Boolean) -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        val btnCol = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)

        Column(modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).padding(if (maxWidth >= 600.dp) 24.dp else 16.dp)) {
            Spacer(modifier = Modifier.height(52.dp))
            Text("GESTOR DE VISIBILIDAD", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(secciones.withIndex().toList()) { (indiceLibro, sec) ->
                    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).animateContentSize()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("Libro $indiceLibro: ${sec.nombre}")
                            Text(if (sec.visible) "Estado: Visible" else "Estado: Oculta")
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onCambiarVisibilidad(sec.id) }, colors = btnCol) { Text(if (sec.visible) "Ocultar" else "Mostrar") }
                                if (!sec.esDonaciones) {
                                    Button(onClick = { onMover(indiceLibro, true) }, modifier = Modifier.semantics { contentDescription = "Subir sección ${sec.nombre}" }, colors = btnCol) { Text("↑") }
                                    Button(onClick = { onMover(indiceLibro, false) }, modifier = Modifier.semantics { contentDescription = "Bajar sección ${sec.nombre}" }, colors = btnCol) { Text("↓") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// 9 f: Sala de Gestor de Empleados (Admin, tarjetas expandibles con animación y diseño adaptable)
@Composable
fun PantallaAdminEmpleados(empleados: List<UsuarioApp>, horaReal: String, totalAdultos: Int, totalTemporales: Int, saludoTexto: String) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
        Column(modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).padding(if (maxWidth >= 600.dp) 24.dp else 16.dp)) {
            Spacer(modifier = Modifier.height(52.dp))
            Text("GESTOR DE EMPLEADOS", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            Text("Hora: $horaReal", color = MaterialTheme.colorScheme.onBackground)
            Spacer(modifier = Modifier.height(8.dp))
            Text("Empleados totales: ${empleados.size}", color = MaterialTheme.colorScheme.onBackground)
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text("LISTA DE EMPLEADOS", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)

            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                items(empleados, key = { it.id }) { usuario ->
                    var expandida by remember(usuario.id) { mutableStateOf(false) }
                    // Animación de color de fondo al expandir/contraer la tarjeta
                    val colorTarjeta by animateColorAsState(
                        targetValue = if (expandida) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                        label = "colorTarjeta"
                    )
                    Card(
                        colors = CardDefaults.cardColors(containerColor = colorTarjeta, contentColor = MaterialTheme.colorScheme.onSurface),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).animateContentSize().clickable { expandida = !expandida }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("ID: ${usuario.id} - ${usuario.nombre}")
                            Text(if (expandida) "▲ Ocultar detalles" else "▼ Toca para ver detalles", style = MaterialTheme.typography.bodySmall)
                            if (expandida) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text("Edad: ${usuario.edad ?: "No registrada"}")
                                Text("Grupo de edad: ${usuario.clasificacionEdad}")
                                Text("Tipo de empleado: ${usuario.tipoEmpleado}")
                            }
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            Text("RESULTADOS", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
            Text("Empleados adultos: $totalAdultos", color = MaterialTheme.colorScheme.onBackground)
            Text("Empleados temporales: $totalTemporales", color = MaterialTheme.colorScheme.onBackground)
            Spacer(modifier = Modifier.height(8.dp))
            Text(saludoTexto, modifier = Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onBackground)
        }
    }
}

// 9 f: Vista de solo lectura con zoom multitáctil en imágenes y márgenes adaptables (ayuda de IA en sintaxis)
@Composable
fun PantallaLecturaSeccion(secciones: List<SeccionApp>, seccionId: Int) {
    val seccion = secciones.getOrNull(secciones.indexOfFirst { it.id == seccionId })

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        val paddingTexto = if (maxWidth >= 600.dp) 40.dp else 20.dp

        if (seccion == null) {
            Text("Esta sección aún no tiene contenido.", color = MaterialTheme.colorScheme.onBackground)
        } else if (seccion.hojas.isEmpty()) {
            if (seccion.esDonaciones) {
                Image(painterResource(id = R.drawable.donaciones_patrocinios), seccion.nombre, Modifier.fillMaxSize())
            } else {
                Text("Esta sección aún no tiene contenido.", color = MaterialTheme.colorScheme.onBackground)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(seccion.hojas) { hoja ->
                    var zoomActivo by remember(hoja.id) { mutableStateOf(false) }
                    var escala by remember(hoja.id) { mutableFloatStateOf(1f) }

                    if (hoja.imagenUrl != null) {
                        // Imagen interactiva: al tocar activa el gesto de zoom con pellizco (1x a 3x)
                        ImagenDesdeUrl(
                            url = hoja.imagenUrl, descripcion = hoja.contenido,
                            modifier = Modifier.fillParentMaxSize().clickable { zoomActivo = !zoomActivo; if (!zoomActivo) escala = 1f }
                                .graphicsLayer(scaleX = escala, scaleY = escala)
                                .then(if (zoomActivo) Modifier.pointerInput(hoja.id) { detectTransformGestures { _, _, zoom, _ -> escala = (escala * zoom).coerceIn(1f, 3f) } } else Modifier)
                        )
                    } else if (seccion.esDonaciones && (hoja.contenido == "Donaciones y Patrocinios" || hoja.contenido.isBlank())) {
                        Image(painterResource(id = R.drawable.donaciones_patrocinios), "Donaciones y Patrocinios", Modifier.fillParentMaxSize())
                    } else {
                        Column(modifier = Modifier.fillMaxWidth().padding(paddingTexto)) {
                            Spacer(modifier = Modifier.height(52.dp))
                            Text(hoja.contenido, color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                }
            }
        }
    }
}

// Plantilla Android Studio
@Composable
fun Greeting(name: String, modifier: Modifier = Modifier) {
    Text(text = "Hello $name!", modifier = modifier, color = Color.White)
}