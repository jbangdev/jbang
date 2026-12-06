@file:DependsOn("com.google.code.gson:gson:2.11.0")

import com.google.gson.Gson

println("MAIN.KTS " + Gson().toJson(args.toList()))
