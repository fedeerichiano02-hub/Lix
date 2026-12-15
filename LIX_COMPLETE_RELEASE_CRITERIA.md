# Lix — criterios obligatorios de la APK completa

Este documento define cuándo una versión puede considerarse la primera entrega completa. Una compilación que solo abre, compila o muestra módulos no cumple estos criterios.

## 1. Entrega única

- Una sola aplicación Android, una sola instalación, un solo icono y una sola APK.
- No se deben pedir APK adicionales para activar el modelo, la biblioteca, la memoria o las herramientas de Godot.
- El modelo y los paquetes de conocimiento pueden venir dentro de la APK o descargarse desde la propia aplicación a su almacenamiento privado. Esa descarga interna no puede requerir instalar otra aplicación.
- No entregar APK intermedias como si fueran la versión final.

## 2. Identidad visual y uso

- Interfaz tecnológica futurista combinada con minimalismo.
- Tema oscuro, azul/cian eléctrico y efectos de luz discretos; diseño limpio y profesional, sin sobrecargar la pantalla.
- La conversación debe ser la experiencia principal, no una pantalla compuesta solo por botones o cuadros emergentes.
- Respuestas en flujo, historial legible, estados claros de carga/error y navegación coherente.
- El teclado nunca debe tapar el campo de escritura, el texto ni el cursor. La conversación debe desplazarse correctamente al abrirse el teclado.

## 3. Cerebro local e independencia

- Integrar el modelo Qwen3 1.7B GGUF definido para la primera etapa mediante el motor nativo local de llama.cpp.
- La conversación principal debe usar ese motor local; no puede depender de OpenRouter, OpenAI, claves API ni servicios externos.
- El modelo debe quedar instalado en el almacenamiento privado de Lix, con control de integridad, espacio disponible, progreso, reintentos y recuperación ante interrupciones.
- Una vez instalado el modelo y los archivos de conocimiento, conversar y consultar la biblioteca debe funcionar sin conexión.
- Internet queda como opción para descargar actualizaciones o realizar búsquedas web solicitadas; nunca como requisito para el cerebro principal.

## 4. Conversación y memoria

- Conversación natural en español rioplatense como idioma principal, con comprensión multilingüe.
- Mantener contexto reciente durante la conversación y guardar historial de forma persistente.
- Separar historial de conversación, memoria explícita del usuario y biblioteca documental.
- Permitir consultar, revisar y borrar memoria; no afirmar que algo quedó guardado si la operación falló.
- No mostrar al usuario sistemas de tokens, claves API ni configuración obligatoria de proveedores externos.

## 5. Biblioteca interna de conocimiento

- Permitir seleccionar archivos desde el teléfono e importarlos desde la propia aplicación.
- Conservar el archivo original y crear una copia de trabajo/indexación dentro del almacenamiento privado de Lix.
- Registrar nombre, idioma, tema, fecha, estado de importación y huella para detectar duplicados o actualizaciones.
- Extraer texto, dividirlo en fragmentos consultables e indexarlo localmente para recuperar solo los pasajes relevantes.
- La primera matriz de pruebas debe incluir TXT, Markdown, JSON, CSV, HTML, PDF y DOCX. Los formatos que no se puedan leer deben informarse claramente; nunca marcar como importado algo que no se pudo procesar.
- La biblioteca no debe volver a entrenar el modelo automáticamente cada vez que se importa un archivo. Consultar conocimiento y entrenar un modelo son procesos separados.
- Debe poder exportarse en un único ZIP con los originales y un manifiesto; la inclusión opcional del GGUF permite trasladar el conjunto a una PC.
- Al terminar la importación, confirmar que el archivo quedó realmente guardado e indexado. La confirmación debe reflejar el resultado real.

## 6. Herramientas de desarrollo de videojuegos

- Mantener el enfoque de Lix como asistente de desarrollo de videojuegos y, en particular, la integración con Godot.
- Permitir autorizar una carpeta de proyecto desde Android, inspeccionar su estructura y leer/escribir los archivos autorizados.
- Ayudar a crear, revisar y corregir scripts, escenas, recursos y sistemas de juego.
- Conservar las funciones existentes de tareas en segundo plano solo cuando estén integradas, sean comprobables y no dependan de un servicio remoto oculto.
- No afirmar que un proyecto fue ejecutado o probado si no se ejecutó realmente.

## 7. Rendimiento y compatibilidad

- Orientar la primera compilación al POCO C65 de 8 GB de RAM y Android 15.
- Incluir una orden de benchmark local para medir la velocidad real de carga, procesamiento de entrada y generación del modelo en el dispositivo.
- Medir tiempos reales de carga y generación, consumo de memoria, almacenamiento y estabilidad. No prometer velocidades antes de medirlas en el teléfono.
- Manejar poca memoria, falta de espacio, cancelación de generación, rotación/recreación de actividad y cierre inesperado sin corromper la biblioteca.
- Incluir una prueba de rendimiento accesible desde Lix.

## 8. Condiciones para publicar la APK

No se declara lista hasta que se cumpla todo lo siguiente:

1. El proyecto compila desde una rama limpia y reproducible.
2. El motor local carga el GGUF y responde sin internet ni clave API.
3. El historial y la memoria persisten después de cerrar y abrir la app.
4. La importación, indexación y consulta de archivos se verifican con archivos de prueba.
5. La interfaz, el teclado y las herramientas principales de Godot pasan pruebas de funcionamiento.
6. La APK contiene una sola aplicación instalable, tiene firma verificable y supera las comprobaciones de integridad y manifiesto.
7. Se entrega un único archivo APK final con su tamaño y SHA-256 informados, junto con las limitaciones conocidas.

**Regla de publicación:** compilar correctamente no equivale a tener Lix completa. Si falta cualquiera de estos puntos, la APK no se anuncia como entrega final.
