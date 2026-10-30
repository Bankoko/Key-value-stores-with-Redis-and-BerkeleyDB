## Installation (WSL)

`sudo apt-get update`  
`sudo apt-get install build-essential libdb-dev python3-pip python3-venv`   

"build-essential" is a meta-package to compile C and C++ (contains gcc and g++ compilers and Make).  
"libdb-dev" contains the compiled code and header files of the DBMS BerkeleyDB.  

`dpkg -L libdb5.3-dev`  
dpkg (Debian Package) is a low level tool to handle packages. This command allow to list all files of the libdb-dev package.  
  
"/img/dpkg libdb-dev.PNG" shows that there are:
* header files: where db.h is the most recent and db_185.h is used for old system compatibility. They are included in the C program to define struct and functions of the DBMS which would be used in a program involving it. For example, the most important struct is __db (typedef DB for code application). It allows to create the DB with its type (DB_BTREE, DB_HASH, etc..), flags, db file name and access restrictions (see "/img/DB struct.PNG")
* archive files: libdb.a is a static library file. Those files are fully integrated in the compiled application (in C for example).
* shared object: libdb.so is a dynamic library that is load and executed at run-time by the process running the application (in Python for example).

The used of the .so implies that the compiled program is lighter but needs that the library is installed on every machine using the program (dependency). On the other hand, the use of the .a makes the application heavier but implies less dependencies. Using the .a instead of the .so does not make the program necessarily faster. 

In practice, we write our C code with `#include <lib.h>`. The pre-processor will copy the content of the header file to the C file and check that the code is well-written (such as functions are called correctly). To compile, we need to link libdb.so: `-ldb` is the flag that does that.
  
`gcc app.c -o app -ldb`  
`./app`  

One important thing to note: by default, programs are mono-process and single-threaded. Hence, in our case, the same thread executes both the application code and the internal database functions. Therefore, if a database function crashes: the whole application crashes. This is an important trade-off. We get rid of the Client-Server communication so it is faster but there are no encapsulation so the program is weaker.

## Python  
We can use the DBMS with another programming language, for example Python. The steps:
1) create a virtual environment and activate  
`python3 -m venv venv`  
`source .venv/bin/activate`  
2) `pip install berkeleydb`  
3) to use it : `from berkeleydb import db`

Therefore, the library would be installed at ".venv/lib/python3.12/site-packages/berkeleydb/".

This Python library can be seen as a layer of abstraction that allows to load and execute functions of the DBMS. It is a bridge between the Python program and the C API code. Each function of te C API code is mapped to a Python function: when we call the Python function, it calls the C function of the DBMS. Here again, it is single-threaded: the Python program calls a Python function that calls a C function of libdb.so.