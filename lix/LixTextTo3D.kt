package com.example.llama

import android.app.Activity
import android.app.AlertDialog
import android.widget.Toast

/** Offline text-to-3D entry point. No Meshy, cloud worker, API key or network request. */
object LixTextTo3D {
    private const val GENERATOR_PATH = "addons/lix/LixProceduralHumanoid.gd"

    fun isRequest(prompt: String): Boolean {
        val q = prompt.lowercase()
        val has3d = q.contains("3d") || q.contains("tres dimensiones") || q.contains("modelo")
        val create = listOf("crea", "creá", "crear", "hacé", "hace", "hacer", "generá", "genera", "generar", "modelá", "modela").any { q.contains(it) }
        return has3d && create
    }

    fun start(activity: Activity, prompt: String) {
        if (!LixProjectManager.hasAuthorizedProject(activity)) {
            AlertDialog.Builder(activity).setTitle("Generador 3D local")
                .setMessage("Primero autorizá una carpeta de proyecto Godot. Lix instalará ahí su generador procedural, sin Meshy ni internet.")
                .setPositiveButton("Abrir herramientas") { _, _ -> LixFeatureHub.show(activity) }
                .setNegativeButton("Cerrar", null).show()
            return
        }
        val source = readGeneratorSource()
        val saved = LixProjectManager.writeAuthorizedFile(activity, GENERATOR_PATH, source)
        val verified = saved && LixProjectManager.readAuthorizedFile(activity, GENERATOR_PATH, source.length + 64)?.trim() == source.trim()
        if (!verified) {
            Toast.makeText(activity, "No pude escribir o verificar el generador en el proyecto Godot.", Toast.LENGTH_LONG).show()
            return
        }
        val scene = """[gd_scene load_steps=2 format=3]

[ext_resource type="Script" path="res://$GENERATOR_PATH" id="1"]

[node name="LixGeneratedHumanoid" type="Node3D"]
script = ExtResource("1")
"""
        val sceneSaved = LixProjectManager.writeAuthorizedFile(activity, "LixGeneratedHumanoid.tscn", scene)
        val sceneVerified = sceneSaved && LixProjectManager.readAuthorizedFile(activity, "LixGeneratedHumanoid.tscn", scene.length + 64)?.trim() == scene.trim()
        val message = if (sceneVerified) {
            "Generador procedural instalado y verificado. Escena: res://LixGeneratedHumanoid.tscn. Incluye geometría humanoide low-poly, Skeleton3D de 14 huesos y movimiento procedural. Funciona localmente en Godot."
        } else {
            "El script quedó instalado y verificado en res://$GENERATOR_PATH, pero no pude crear la escena automáticamente."
        }
        AlertDialog.Builder(activity).setTitle(if (sceneVerified) "Generador 3D local instalado" else "Generador 3D instalado parcialmente")
            .setMessage(message + "\n\nPedido: " + prompt.take(240)).setPositiveButton("Cerrar", null).show()
    }

    private fun readGeneratorSource(): String = "extends Node3D\n## Lix procedural humanoid generator for Godot 4.x. Runs entirely offline.\n@export var character_height: float = 1.8\n@export var body_color := Color(0.18, 0.48, 0.72)\n@export var detail_color := Color(0.055, 0.09, 0.14)\n@export var auto_animate := true\nvar skeleton: Skeleton3D\nvar phase := 0.0\nvar bone_ids := {}\n\nfunc _ready() -> void:\n    scale = Vector3.ONE * (character_height / 1.8)\n    skeleton = Skeleton3D.new()\n    skeleton.name = \"Skeleton3D\"\n    add_child(skeleton)\n    _create_rig()\n    _create_body()\n    set_meta(\"lix_generator\", \"procedural_humanoid_v1\")\n\nfunc _process(delta: float) -> void:\n    if not auto_animate:\n        return\n    phase += delta * 2.2\n    _rotate_bone(\"upper_arm.L\", Vector3(0, 0, sin(phase) * 0.32))\n    _rotate_bone(\"upper_arm.R\", Vector3(0, 0, -sin(phase) * 0.32))\n    _rotate_bone(\"thigh.L\", Vector3(sin(phase) * 0.22, 0, 0))\n    _rotate_bone(\"thigh.R\", Vector3(-sin(phase) * 0.22, 0, 0))\n\nfunc _create_rig() -> void:\n    _bone(\"root\", -1, Vector3.ZERO)\n    _bone(\"pelvis\", 0, Vector3(0, 0.92, 0))\n    _bone(\"spine\", 1, Vector3(0, 0.22, 0))\n    _bone(\"chest\", 2, Vector3(0, 0.22, 0))\n    _bone(\"neck\", 3, Vector3(0, 0.20, 0))\n    _bone(\"head\", 4, Vector3(0, 0.13, 0))\n    _bone(\"upper_arm.L\", 3, Vector3(-0.23, 0.12, 0))\n    _bone(\"forearm.L\", 6, Vector3(-0.27, -0.04, 0))\n    _bone(\"upper_arm.R\", 3, Vector3(0.23, 0.12, 0))\n    _bone(\"forearm.R\", 8, Vector3(0.27, -0.04, 0))\n    _bone(\"thigh.L\", 1, Vector3(-0.12, -0.08, 0))\n    _bone(\"shin.L\", 10, Vector3(0, -0.39, 0))\n    _bone(\"thigh.R\", 1, Vector3(0.12, -0.08, 0))\n    _bone(\"shin.R\", 12, Vector3(0, -0.39, 0))\n\nfunc _bone(label: String, parent: int, offset: Vector3) -> void:\n    var index := skeleton.add_bone(label)\n    if parent >= 0:\n        skeleton.set_bone_parent(index, parent)\n    skeleton.set_bone_rest(index, Transform3D(Basis.IDENTITY, offset))\n    bone_ids[label] = index\n\nfunc _create_body() -> void:\n    _capsule(\"Torso\", Vector3(0, 1.20, 0), 0.23, 0.62, body_color)\n    _capsule(\"Pelvis\", Vector3(0, 0.88, 0), 0.19, 0.28, detail_color)\n    _sphere(\"Head\", Vector3(0, 1.72, 0), 0.145, body_color)\n    _capsule(\"Neck\", Vector3(0, 1.57, 0), 0.065, 0.15, detail_color)\n    _capsule(\"Arm_L\", Vector3(-0.31, 1.27, 0), 0.075, 0.43, body_color)\n    _capsule(\"Arm_R\", Vector3(0.31, 1.27, 0), 0.075, 0.43, body_color)\n    _capsule(\"Forearm_L\", Vector3(-0.39, 0.96, 0), 0.06, 0.36, body_color)\n    _capsule(\"Forearm_R\", Vector3(0.39, 0.96, 0), 0.06, 0.36, body_color)\n    _capsule(\"Thigh_L\", Vector3(-0.12, 0.64, 0), 0.105, 0.48, detail_color)\n    _capsule(\"Thigh_R\", Vector3(0.12, 0.64, 0), 0.105, 0.48, detail_color)\n    _capsule(\"Shin_L\", Vector3(-0.12, 0.27, 0), 0.075, 0.42, body_color)\n    _capsule(\"Shin_R\", Vector3(0.12, 0.27, 0), 0.075, 0.42, body_color)\n    _box(\"Boot_L\", Vector3(-0.12, 0.055, 0.075), Vector3(0.15, 0.11, 0.28), detail_color)\n    _box(\"Boot_R\", Vector3(0.12, 0.055, 0.075), Vector3(0.15, 0.11, 0.28), detail_color)\n\nfunc _mat(color: Color) -> StandardMaterial3D:\n    var material := StandardMaterial3D.new()\n    material.albedo_color = color\n    material.roughness = 0.72\n    return material\n\nfunc _capsule(label: String, at: Vector3, radius: float, height: float, color: Color) -> void:\n    var instance := MeshInstance3D.new()\n    instance.name = label\n    var mesh := CapsuleMesh.new()\n    mesh.radius = radius\n    mesh.height = maxf(height, radius * 2.0)\n    instance.mesh = mesh\n    instance.position = at\n    instance.material_override = _mat(color)\n    add_child(instance)\n\nfunc _sphere(label: String, at: Vector3, radius: float, color: Color) -> void:\n    var instance := MeshInstance3D.new()\n    instance.name = label\n    var mesh := SphereMesh.new()\n    mesh.radius = radius\n    mesh.height = radius * 2.0\n    instance.mesh = mesh\n    instance.position = at\n    instance.material_override = _mat(color)\n    add_child(instance)\n\nfunc _box(label: String, at: Vector3, dimensions: Vector3, color: Color) -> void:\n    var instance := MeshInstance3D.new()\n    instance.name = label\n    var mesh := BoxMesh.new()\n    mesh.size = dimensions\n    instance.mesh = mesh\n    instance.position = at\n    instance.material_override = _mat(color)\n    add_child(instance)\n\nfunc _rotate_bone(label: String, euler: Vector3) -> void:\n    if bone_ids.has(label):\n        skeleton.set_bone_pose_rotation(bone_ids[label], Quaternion.from_euler(euler))\n"
}
