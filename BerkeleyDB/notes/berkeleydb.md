## BerkeleyDB

Berkeley DB is a family of embedded key-value database libraries providing scalable high-performance data management services to applications. [2]

There exists differents types of structures:  
HASH: extended linear hash table 
BTREE: balanced tree (B+ Tree in practice)  
HEAP: fast insert  ...
QUEUE: FIFO structure to store fixed size data values. keys are logical sequence number.  
RECNO: Record Number, ...  

You want to retrieve the value fast => HASH
You want to retrieve ranges of values fast => TREE


[1]https://libdb.org/reference/pdf/guides_programmer_reference.pdf  
[2]https://docs.oracle.com/database/bdb181/  
[3]https://www.oracle.com/webfolder/technetwork/tutorials/tutorial/db/BerkleyDB/InterfaceTour/index.html

