plugins { id("com.android.library") }
android { namespace="nl.tader.system"; compileSdk=36
 defaultConfig { minSdk=27;  }
 testOptions { unitTests { isIncludeAndroidResources=true } }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 
}
dependencies { testImplementation("junit:junit:4.13.2");testImplementation("org.robolectric:robolectric:4.17"); implementation(project(":toolkit"));implementation(project(":bridge")); }
