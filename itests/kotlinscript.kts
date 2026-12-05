///usr/bin/env jbang "$0" "$@" ; exit $?
//DEPS com.google.code.gson:gson:2.11.0

import com.google.gson.Gson

println("KTS " + Gson().toJson(args.toList()))
